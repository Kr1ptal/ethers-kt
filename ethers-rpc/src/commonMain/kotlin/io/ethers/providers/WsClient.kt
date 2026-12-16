package io.ethers.providers

import io.channels.core.Channel
import io.channels.core.ChannelReceiver
import io.channels.core.QueueChannel
import io.ethers.core.Kotlinx
import io.ethers.core.Result
import io.ethers.core.failure
import io.ethers.core.success
import io.ethers.logger.dbg
import io.ethers.logger.err
import io.ethers.logger.getLogger
import io.ethers.logger.inf
import io.ethers.logger.trc
import io.ethers.logger.wrn
import io.ethers.providers.types.BatchRpcRequest
import io.ethers.providers.types.RpcParams
import io.ethers.providers.types.rpcParams
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.concurrent.Volatile
import kotlin.jvm.JvmOverloads
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import io.ktor.client.HttpClient as KtorHttpClient
import kotlinx.coroutines.channels.Channel as CoroutineChannel
import kotlinx.serialization.json.JsonElement as KJsonElement

/**
 * [JsonRpcClient] implementation via WS transport. Supports single, batch, and subscription requests.
 *
 * Reconnection happens automatically when WS connection is in dropped / fail state. All unfinished requests for which
 * the response was not received are automatically resubmitted when new connection is established.
 *
 * A subscription's stream never skips an event silently: if an event can't be decoded, or the server rejects the
 * subscription when it is renewed after a reconnect, the error is logged and the stream is closed. Events received
 * before that can still be read.
 */
class WsClient(
    url: String,
    client: KtorHttpClient,
    headers: Map<String, String> = emptyMap(),
    private val resubscribeOnReconnect: Boolean = true,
    private val connectTimeoutMs: Long = 10_000L,
    private val readTimeoutMs: Long = 30_000L,
    private val subscriptionDescriptor: SubscriptionDescriptor = SubscriptionDescriptor.ETHEREUM,
) : JsonRpcClient {
    @JvmOverloads
    constructor(url: String, config: RpcClientConfig = RpcClientConfig()) : this(
        url,
        config.client!!,
        config.requestHeaders,
        config.resubscribeOnReconnect,
        config.connectTimeoutMs,
        config.readTimeoutMs,
        config.subscriptionDescriptor,
    )

    /**
     * A child of the supplied client, sharing its engine and configuration but owning its own lifecycle.
     *
     * ktor ref-counts engine users, so [close] tears down only this client: the caller's client, or
     * [RpcClientConfig]'s shared default, and the connection pool underneath, all survive.
     */
    private val client = client.config { }

    private val LOG = getLogger()

    // these are modified by a single thread
    private val pendingSendRequests = ArrayDeque<PendingRequest<*>>()
    private val pendingSendBatchRequests = ArrayDeque<PendingBatchRequest>()
    private val pendingSendSubscriptionRequests = ArrayDeque<PendingSubscriptionRequest<*>>()
    private val inFlightRequests = HashMap<Long, PendingRequest<*>>()
    private val inFlightBatchRequests = HashMap<Long, Pair<PendingBatchRequest, HashMap<Long, Int>>>()
    private val inFlightSubscriptionRequests = HashMap<Long, PendingSubscriptionRequest<*>>()
    private val requestIdToSubscription = HashMap<Long, Subscription<*>>()
    private val serverIdToSubscription = HashMap<kotlinx.serialization.json.JsonPrimitive, Subscription<*>>()

    // Wakes the processor loop. Conflated: many signals collapse into one pending wakeup, and a signal raised
    // while the processor is busy is retained instead of being lost, which a condition variable would drop.
    private val eventSignal = CoroutineChannel<Unit>(CoroutineChannel.CONFLATED)

    // Completed by the socket coroutine when the current connection opens / closes. Recreated per attempt.
    // Unlike a condition variable these carry their state, so a connection that opens before the processor
    // starts waiting is observed rather than missed.
    @Volatile
    private var connectionOpened = CompletableDeferred<Unit>()

    @Volatile
    private var connectionClosed = CompletableDeferred<Unit>()

    // WebSocket messages have one producer (the socket coroutine) and one consumer (the processor coroutine).
    private val messageQueue = QueueChannel.spscUnbounded<String>()

    // Requests may be submitted concurrently, but are all consumed by the processor coroutine.
    private val requestQueue = QueueChannel.mpscUnbounded<PendingRequest<*>>()
    private val batchRequestQueue = QueueChannel.mpscUnbounded<PendingBatchRequest>()
    private val subscriptionQueue = QueueChannel.mpscUnbounded<PendingSubscriptionRequest<*>>()
    private val unsubscribeQueue = QueueChannel.mpscUnbounded<Long>()

    /** Where the scan found a notification's fields; only the processor loop uses it, one message at a time. */
    private val notificationPosition = WsMessageScanner.NotificationPosition()

    private val reconnect = atomic(false)
    private val stopping = atomic(false)

    private val wsScope = CoroutineScope(asyncDispatcher + SupervisorJob())
    private val processorScopeJob = SupervisorJob()
    private val processorScope = CoroutineScope(asyncDispatcher + processorScopeJob)
    private val wsUrl = url.replace("http://", "ws://").replace("https://", "wss://")
    private val wsHeaders = headers

    @Volatile
    private var currentSession: DefaultClientWebSocketSession? = null

    @Volatile
    private var wsJob: Job? = null

    private val processorJob: Job

    private fun openWebSocket(): Job {
        connectionOpened = CompletableDeferred()
        connectionClosed = CompletableDeferred()
        val opened = connectionOpened
        val closed = connectionClosed

        return wsScope.launch {
            try {
                client.webSocket(wsUrl, request = {
                    wsHeaders.forEach { (k, v) -> headers.append(k, v) }
                }) {
                    currentSession = this
                    LOG.inf { "WebSocket connection opened" }
                    opened.complete(Unit)

                    try {
                        for (frame in incoming) {
                            when (frame) {
                                is Frame.Text -> {
                                    messageQueue.enqueue(frame.readText())
                                    signalEvent()
                                }
                                is Frame.Close -> {
                                    LOG.dbg { "WebSocket connection closing (server close frame)" }
                                    break
                                }
                                else -> throw Exception("Binary messages are not supported")
                            }
                        }
                    } finally {
                        currentSession = null
                        closed.complete(Unit)
                        if (!stopping.value) requestReconnect()
                    }
                }
            } catch (e: Throwable) {
                when {
                    stopping.value -> LOG.dbg(e) { "WebSocket failure ignored because we are stopping" }
                    e is kotlinx.coroutines.CancellationException -> LOG.dbg { "WebSocket coroutine cancelled" }
                    else -> LOG.err(e) { "WebSocket failure" }
                }
                currentSession = null
                closed.complete(Unit)
                if (!stopping.value && e !is kotlinx.coroutines.CancellationException) requestReconnect()
            }
        }
    }

    /** Send [request], the UTF-8 text of a JSON-RPC request or batch, as one text frame. */
    private suspend fun wsSend(request: ByteArray): Boolean {
        val session = currentSession ?: return false
        return try {
            session.send(Frame.Text(true, request))
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Wake the processor loop. Safe to call from any thread and from non-suspending code. */
    private fun signalEvent() {
        eventSignal.trySend(Unit)
    }

    /** Suspend until the processor is woken, or [timeout] elapses. */
    private suspend fun awaitEvent(timeout: Duration) {
        withTimeoutOrNull(timeout) { eventSignal.receive() }
    }

    private fun requestReconnect() {
        reconnect.value = true
        signalEvent()
    }

    init {
        processorJob = processorScope.launch(CoroutineName("WsClient-Processor")) {
            LOG.inf { "Starting WebSocket processor coroutine and connecting to websocket" }

            wsJob = openWebSocket()
            withTimeoutOrNull(connectTimeoutMs.milliseconds) { connectionOpened.await() }

            var requestId = 1L
            var msg: String?
            var unsubscribeRequestId: Long?

            var lastTimeoutCheck = TimeSource.Monotonic.markNow()

            while (!stopping.value) {
                try {
                    // first, process all messages in the queue
                    while (messageQueue.poll().also { msg = it } != null) {
                        LOG.trc { "Processing message: ${msg?.removeSuffix("\n")}" }
                        try {
                            handleMessage(msg!!)
                        } catch (e: Exception) {
                            LOG.err(e) { "Error processing message, skipping: $msg" }
                        }
                    }

                    drainRequestQueuesToPending()

                    // second, check if we need to reconnect
                    if (reconnect.value) {
                        var reconnectSuccessful = false

                        while (!reconnectSuccessful && !stopping.value) {
                            drainRequestQueuesToPending()
                            handleTimeouts(readTimeoutMs.milliseconds)

                            LOG.dbg { "Trying to reconnect WebSocket" }

                            // cancel the old job (its finally block completes `connectionClosed`)
                            val previouslyClosed = connectionClosed
                            wsJob?.cancel()
                            if (currentSession != null) {
                                previouslyClosed.await()
                            }

                            reconnect.value = false

                            wsJob = openWebSocket()
                            val opened = connectionOpened
                            reconnectSuccessful =
                                withTimeoutOrNull(connectTimeoutMs.milliseconds) { opened.await() } != null

                            if (!reconnectSuccessful) {
                                drainRequestQueuesToPending()
                                handleTimeouts(readTimeoutMs.milliseconds)
                                awaitEvent(RECONNECT_BACKOFF)
                            }
                        }

                        if (stopping.value) {
                            break
                        }

                        // re-queue all requests
                        if (inFlightRequests.isNotEmpty()) {
                            val iter = inFlightRequests.iterator()
                            while (iter.hasNext()) {
                                val value = iter.next().value
                                LOG.dbg { "Re-queued in-flight request: $value" }
                                requestQueue.enqueue(value)
                                iter.remove()
                            }
                        }

                        // re-queue all batch requests
                        if (inFlightBatchRequests.isNotEmpty()) {
                            val iter = inFlightBatchRequests.iterator()
                            while (iter.hasNext()) {
                                val (batchReq, _) = iter.next().value
                                LOG.dbg { "Re-queued in-flight batch request: $batchReq" }
                                batchRequestQueue.enqueue(batchReq)
                                iter.remove()
                            }
                        }

                        // re-queue all subscription requests
                        if (inFlightSubscriptionRequests.isNotEmpty()) {
                            val iter = inFlightSubscriptionRequests.iterator()
                            while (iter.hasNext()) {
                                val value = iter.next().value
                                LOG.dbg { "Re-queued in-flight subscription request: $value" }
                                subscriptionQueue.enqueue(value)
                                iter.remove()
                            }
                        }

                        // handle existing streams: either resubscribe or close them
                        if (resubscribeOnReconnect) {
                            // Numeric IDs may be reused in a new session. Retire all old routes before
                            // installing any new ones, and don't resurrect streams closed while offline.
                            serverIdToSubscription.clear()
                            val subscriptions = requestIdToSubscription.iterator()
                            while (subscriptions.hasNext()) {
                                val (id, sub) = subscriptions.next()
                                if (sub.closed.value) {
                                    subscriptions.remove()
                                    continue
                                }
                                LOG.dbg { "Resubscribing stream with ID: $id" }
                                sub.awaitingResubscribe = true
                                wsSend(buildJsonRpcRequest(sub.descriptor.subscribeMethod, id, sub.params))
                            }
                        } else {
                            for ((id, sub) in requestIdToSubscription) {
                                LOG.dbg { "Closing stream on reconnect: $id" }
                                sub.stream.close()
                            }
                            requestIdToSubscription.clear()
                            serverIdToSubscription.clear()
                        }
                    }

                    // third, process all single and batch requests in the queue
                    while (pendingSendRequests.isNotEmpty()) {
                        val pending = pendingSendRequests.first()
                        val id = requestId++
                        val req = buildJsonRpcRequest(pending.method, id, pending.params)
                        LOG.trc { "Processing request: ${req.decodeToString()}" }
                        if (wsSend(req)) {
                            pendingSendRequests.removeFirst()
                            inFlightRequests[id] = pending
                        } else {
                            requestReconnect()
                            break
                        }
                    }

                    while (pendingSendBatchRequests.isNotEmpty()) {
                        val pending = pendingSendBatchRequests.first()
                        var batchId = -1L
                        val idToIndex = HashMap<Long, Int>(pending.request.requests.size, 1.0F)

                        val req = buildJsonRpcBatch(pending.request.requests, pending.params) { i ->
                            val id = requestId++
                            if (batchId == -1L) batchId = id
                            idToIndex[id] = i
                            id
                        }
                        LOG.trc { "Processing batch request: ${req.decodeToString()}" }

                        if (wsSend(req)) {
                            pendingSendBatchRequests.removeFirst()
                            inFlightBatchRequests[batchId] = Pair(pending, idToIndex)
                        } else {
                            requestReconnect()
                            break
                        }
                    }

                    // fourth, process all subscription requests in the queue
                    while (pendingSendSubscriptionRequests.isNotEmpty()) {
                        val pending = pendingSendSubscriptionRequests.first()
                        if (pending.response.isCancelled) {
                            pendingSendSubscriptionRequests.removeFirst()
                            continue
                        }
                        val id = requestId++
                        val req = buildJsonRpcRequest(pending.descriptor.subscribeMethod, id, pending.params)
                        LOG.trc { "Processing subscription request: ${req.decodeToString()}" }
                        if (wsSend(req)) {
                            pendingSendSubscriptionRequests.removeFirst()
                            inFlightSubscriptionRequests[id] = pending
                        } else {
                            requestReconnect()
                            break
                        }
                    }

                    // fifth, process all unsubscribe requests in the queue
                    while (unsubscribeQueue.poll().also { unsubscribeRequestId = it } != null) {
                        val sub = requestIdToSubscription[unsubscribeRequestId!!] ?: continue
                        // Wait for the new ID if close races a reconnect handshake. The response handler
                        // requeues this close, so we never unsubscribe an old ID in the new session.
                        if (sub.awaitingResubscribe) continue
                        requestIdToSubscription.remove(unsubscribeRequestId!!)

                        LOG.trc { "Unsubscribing from stream: ${sub.serverId}" }
                        serverIdToSubscription.remove(sub.serverId)

                        val id = requestId++
                        val req = buildJsonRpcRequest(sub.descriptor.unsubscribeMethod, id, rpcParams(sub.serverId))

                        LOG.trc { "Processing unsubscribe request: ${req.decodeToString()}" }
                        wsSend(req)
                    }

                    // check and handle timed-out requests every 1000ms
                    if (lastTimeoutCheck.elapsedNow() > 1000.milliseconds) {
                        handleTimeouts(readTimeoutMs.milliseconds)
                        lastTimeoutCheck = TimeSource.Monotonic.markNow()
                    }

                    if (messageQueue.isEmpty &&
                        requestQueue.isEmpty &&
                        batchRequestQueue.isEmpty &&
                        subscriptionQueue.isEmpty &&
                        unsubscribeQueue.isEmpty
                    ) {
                        awaitEvent(IDLE_POLL_INTERVAL)
                    }
                } catch (e: Exception) {
                    LOG.err(e) { "Exception when processing events, reconnecting WebSocket" }
                    reconnect.value = true
                }
            }

            // shutdown: cancel WS, expire all remaining requests, close subscriptions
            wsJob?.cancel()
            handleTimeouts(Duration.ZERO)
            for ((_, subscription) in requestIdToSubscription) {
                subscription.stream.close()
            }

            requestIdToSubscription.clear()
            serverIdToSubscription.clear()
        }
    }

    private fun drainRequestQueuesToPending() {
        var request: PendingRequest<*>?
        while (requestQueue.poll().also { request = it } != null) {
            pendingSendRequests.addLast(request!!)
        }

        var batchRequest: PendingBatchRequest?
        while (batchRequestQueue.poll().also { batchRequest = it } != null) {
            pendingSendBatchRequests.addLast(batchRequest!!)
        }

        var subscriptionRequest: PendingSubscriptionRequest<*>?
        while (subscriptionQueue.poll().also { subscriptionRequest = it } != null) {
            pendingSendSubscriptionRequests.addLast(subscriptionRequest!!)
        }
    }

    private fun <T : Any> QueueChannel<T>.enqueue(element: T) {
        check(offer(element)) { "Failed to enqueue element" }
    }

    private fun handleTimeouts(timeout: Duration) {
        removeTimedOutRequests(inFlightRequests, timeout)
        removeTimedOutRequests(inFlightSubscriptionRequests, timeout)
        removeTimedOutBatchRequests(timeout)
        removeTimedOutPending(pendingSendRequests, timeout)
        removeTimedOutPending(pendingSendBatchRequests, timeout)
        removeTimedOutPending(pendingSendSubscriptionRequests, timeout)
    }

    private fun <T : ExpiringRequest> removeTimedOutPending(pending: ArrayDeque<T>, timeout: Duration) {
        pending.removeAll { it.expireIfTimedOut(timeout) }
    }

    private fun removeTimedOutBatchRequests(timeout: Duration) {
        if (timeout.inWholeMilliseconds < 0 || inFlightBatchRequests.isEmpty()) {
            return
        }

        val iter = inFlightBatchRequests.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            val (batchRequest, _) = entry.value
            if (batchRequest.expireIfTimedOut(timeout)) {
                LOG.wrn { "Batch request timed out: ID ${entry.key}" }
                iter.remove()
            }
        }
    }

    private fun <T : ExpiringRequest> removeTimedOutRequests(requests: MutableMap<Long, T>, timeout: Duration) {
        if (timeout.inWholeMilliseconds < 0 || requests.isEmpty()) {
            return
        }

        val iter = requests.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.value.expireIfTimedOut(timeout)) {
                LOG.wrn { "Request timed out: ID ${entry.key}" }
                iter.remove()
            }
        }
    }

    private fun handleMessage(text: String) {
        if (handleResponseDirectly(text) || handleNotificationDirectly(text)) return

        val element = Kotlinx.DEFAULT.parseToJsonElement(text)

        if (element is JsonArray) {
            handleBatchResponse(text, element)
            return
        }

        val obj = element.jsonObject
        val id = obj["id"]?.jsonPrimitive?.longOrNull ?: -1L
        val method = obj["method"]?.jsonPrimitive?.content
        val resultEl = obj["result"]
        val paramsEl = obj["params"]
        val errorEl = obj["error"]
        val error = if (errorEl != null && errorEl !is JsonNull) RpcError.fromJsonObject(errorEl.jsonObject) else null

        // DO NOT CHANGE ORDER OF THESE OPERATIONS
        when {
            method != null && paramsEl != null -> handleNotification(method, paramsEl.jsonObject)
            id != -1L && error != null -> handleResponse(id, null, error)
            id != -1L && resultEl != null -> handleResponse(id, resultEl, null)
            else -> {
                val invalid = RpcError(
                    RpcError.CODE_INVALID_RESPONSE,
                    "Invalid response",
                    JsonPrimitive(text),
                )

                if (id != -1L) {
                    handleResponse(id, null, invalid)
                } else {
                    throw Exception("Invalid response: $text")
                }
            }
        }
    }

    /**
     * Decode a response to a single call straight into its result, without a JSON tree, and complete the call. Returns
     * false, leaving the message to the tree route, if it is anything else or does not decode; the tree route then
     * gives the outcome it always has.
     */
    private fun handleResponseDirectly(text: String): Boolean {
        val id = WsMessageScanner.responseId(text)
        if (id == WsMessageScanner.NONE) return false
        val request = inFlightRequests[id] ?: return false
        return completeDirectly(id, request, text)
    }

    private fun <T> completeDirectly(id: Long, request: PendingRequest<T>, text: String): Boolean {
        // the same outcomes, in the same order, as handleMessage gives on a tree: an error wins over a result
        val response = try {
            val fields = Kotlinx.DEFAULT.decodeFromString(RpcResponseFieldsDeserializer(request.resultDeserializer), text)
            // the scan stopped at the first id: a later method, or a different last id, is for the tree route to route
            if (fields.hasMethod || (fields.id as? JsonPrimitive)?.longOrNull != id) return false
            val error = fields.error
            when {
                error != null && error !is JsonNull -> failure(RpcError.fromJsonObject(error.jsonObject))
                // the result is only absent while hasResult is false, so it holds a T, which may itself be nullable
                @Suppress("UNCHECKED_CAST")
                fields.hasResult
                -> success(fields.result as T)
                else -> failure(RpcError(RpcError.CODE_INVALID_RESPONSE, "Invalid response", JsonPrimitive(text)))
            }
        } catch (_: Exception) {
            return false
        }

        inFlightRequests.remove(id)
        LOG.trc { "Handled response for request $id: $response" }
        request.response.complete(response)
        return true
    }

    private fun handleBatchResponse(text: String, array: JsonArray) {
        var batch: PendingBatchRequest? = null
        var requestIndexPerId: HashMap<Long, Int>? = null

        try {
            for (element in array) {
                val obj = element.jsonObject
                val responseId = obj["id"]?.jsonPrimitive?.longOrNull ?: -1L

                if (batch == null && responseId != -1L) {
                    val data = getBatchFromRequestId(responseId)
                    if (data != null) {
                        batch = data.first
                        requestIndexPerId = data.second
                    }
                }

                val errorEl = obj["error"]
                val resultEl = obj["result"]
                val error = if (errorEl != null && errorEl !is JsonNull) RpcError.fromJsonObject(errorEl.jsonObject) else null

                if (batch == null || requestIndexPerId == null || responseId == -1L) {
                    throw Exception("Invalid response, no matching batch found for ID $responseId: $text")
                }

                val responseIndex = requestIndexPerId[responseId]!!

                val response = when {
                    resultEl == null && error == null -> HttpClient.ERROR_INVALID_RESPONSE
                    resultEl != null -> decodeResult(batch.request.requests[responseIndex].resultDeserializer, resultEl)
                    else -> failure(error!!)
                }

                batch.request.complete(responseIndex, response)
            }
        } catch (e: Exception) {
            // the batch has already left the in-flight requests, so fail the calls this response did not answer
            val unanswered = batch
            if (unanswered != null) {
                val invalid = failure(RpcError(RpcError.CODE_INVALID_RESPONSE, "Invalid batch response: ${e.message}", JsonPrimitive(text), e))
                for (i in unanswered.request.responses.indices) unanswered.request.complete(i, invalid)
                unanswered.response.complete(false)
            }
            throw e
        }

        // the batch has left the in-flight requests, so a call the response did not answer would never time out
        if (batch != null) {
            batch.response.complete(!batch.request.failUnanswered(HttpClient.missingResponse(text)))
        }
    }

    private fun getBatchFromRequestId(requestId: Long): Pair<PendingBatchRequest, HashMap<Long, Int>>? {
        val directMatch = inFlightBatchRequests.remove(requestId)
        if (directMatch != null) {
            return directMatch
        }

        for ((batchId, data) in inFlightBatchRequests) {
            if (data.second.containsKey(requestId)) {
                return inFlightBatchRequests.remove(batchId)
            }
        }

        return null
    }

    private fun handleResponse(id: Long, resultElement: KJsonElement?, error: RpcError?) {
        val request = inFlightRequests.remove(id)
        if (request != null) {
            handleRequestResponse(id, request, resultElement, error)
            return
        }

        val subscriptionRequest = inFlightSubscriptionRequests.remove(id)
        if (subscriptionRequest != null) {
            handleSubscriptionResponse(id, subscriptionRequest, resultElement, error)
            return
        }

        val resubscribed = requestIdToSubscription[id]
        if (resubscribed != null) {
            handleResubscriptionResponse(id, resubscribed, resultElement, error)
        }
    }

    private fun <T> handleRequestResponse(
        id: Long,
        request: PendingRequest<T>,
        resultElement: KJsonElement?,
        error: RpcError?,
    ) {
        // decide on the element, not the decoded value: a null result, e.g. for an unknown transaction, is a success
        val response = when {
            error != null -> failure(error)
            resultElement != null -> decodeResult(request.resultDeserializer, resultElement)
            else -> HttpClient.ERROR_INVALID_RESPONSE
        }

        LOG.trc { "Handled response for request $id: $response" }
        request.response.complete(response)
    }

    /**
     * Decode a received result. A result that does not decode fails its call: the call has already left the in-flight
     * requests, so throwing here would leave it waiting forever.
     */
    private fun <T> decodeResult(deserializer: DeserializationStrategy<T>, element: KJsonElement): Result<T, RpcError> {
        return try {
            success(Kotlinx.DEFAULT.decodeFromJsonElement(deserializer, element))
        } catch (e: Exception) {
            LOG.err(e) { "Error decoding result: $element" }
            failure(RpcError(RpcError.CODE_CALL_FAILED, e.message ?: "result decoding failed", null, e))
        }
    }

    private fun <T : Any> handleSubscriptionResponse(
        id: Long,
        request: PendingSubscriptionRequest<T>,
        resultElement: KJsonElement?,
        error: RpcError?,
    ) {
        if (error != null) {
            request.response.complete(failure(error))
        } else if (resultElement !is JsonPrimitive || resultElement is JsonNull) {
            val invalid = RpcError(RpcError.CODE_INVALID_RESPONSE, "Invalid subscription id: $resultElement")
            request.response.complete(failure(invalid))
        } else {
            val closed = atomic(false)
            val subscription = Subscription(
                requestId = id,
                serverId = resultElement,
                descriptor = request.descriptor,
                params = request.params,
                closed = closed,
                resultDeserializer = request.resultDeserializer,
                stream = QueueChannel.spscUnbounded {
                    closed.value = true
                    unsubscribeQueue.enqueue(id)
                    signalEvent()
                },
            )

            requestIdToSubscription[id] = subscription
            serverIdToSubscription[subscription.serverId] = subscription

            if (!request.response.complete(success(subscription.stream))) subscription.stream.close()
        }

        LOG.trc { "Handled response for subscription request $id" }
    }

    private fun <T : Any> handleResubscriptionResponse(
        id: Long,
        subscription: Subscription<T>,
        resultElement: KJsonElement?,
        error: RpcError?,
    ) {
        if (error != null || resultElement !is JsonPrimitive || resultElement is JsonNull) {
            // the server has no such subscription, so remove it before closing the stream: there is nothing to
            // unsubscribe from, or to renew on the next reconnect
            LOG.err { "Error re-subscribing, closing stream: ${subscription.serverId}, result: $resultElement, error: $error" }
            requestIdToSubscription.remove(id)
            if (serverIdToSubscription[subscription.serverId] === subscription) serverIdToSubscription.remove(subscription.serverId)
            subscription.stream.close()
        } else {
            val newServerId = resultElement
            if (serverIdToSubscription[subscription.serverId] === subscription) serverIdToSubscription.remove(subscription.serverId)
            subscription.serverId = newServerId
            subscription.awaitingResubscribe = false
            serverIdToSubscription[subscription.serverId] = subscription
            if (subscription.closed.value) {
                unsubscribeQueue.enqueue(id)
                signalEvent()
            }
        }

        LOG.trc { "Handled response for re-subscription request $id" }
    }

    private fun handleNotification(method: String, paramsObj: kotlinx.serialization.json.JsonObject) {
        val subscriptionId = paramsObj["subscription"]?.jsonPrimitive ?: return
        val subscription = serverIdToSubscription[subscriptionId] ?: return
        if (method != subscription.descriptor.notificationMethod || subscription.closed.value) return
        deliverFromTree(subscription, subscriptionId, paramsObj)
    }

    private fun <T : Any> deliverFromTree(
        subscription: Subscription<T>,
        subscriptionId: JsonPrimitive,
        paramsObj: kotlinx.serialization.json.JsonObject,
    ) {
        val event = try {
            val resultEl = paramsObj["result"] ?: throw SerializationException("Notification has no 'result'")
            Kotlinx.DEFAULT.decodeFromJsonElement(subscription.resultDeserializer, resultEl)
        } catch (e: Exception) {
            // skipping the event would leave the consumer waiting on a stream with an unnoticed gap, or with no
            // events at all. The close callback unsubscribes.
            LOG.err(e) { "Error decoding event, closing stream: $subscriptionId, params: $paramsObj" }
            subscription.stream.close()
            return
        }
        subscription.deliver(subscriptionId, event)
    }

    /**
     * Decode a notification for an open subscription straight into its event, without a JSON tree, and deliver it.
     * Returns false, leaving the message to the tree route, if it is anything else or does not decode; the tree route
     * then gives the outcome it always has.
     */
    private fun handleNotificationDirectly(text: String): Boolean {
        val position = notificationPosition
        if (!WsMessageScanner.notification(text, position)) return false
        val subscriptionId = position.subscriptionId(text) ?: return false
        val subscription = serverIdToSubscription[subscriptionId] ?: return false
        if (!position.isMethod(text, subscription.descriptor.notificationMethod) || subscription.closed.value) return false
        return deliverDirectly(subscription, subscriptionId, text)
    }

    private fun <T : Any> deliverDirectly(subscription: Subscription<T>, subscriptionId: JsonPrimitive, text: String): Boolean {
        val fields = try {
            Kotlinx.DEFAULT.decodeFromString(subscription.notificationDeserializer, text)
        } catch (_: Exception) {
            return false
        }

        // the scan stopped at the first method and subscription: the tree route reads the last ones, and an id or
        // error that it would fail to read
        if (!fields.hasResult || fields.hasIdOrError || fields.subscription != subscriptionId) return false
        if (fields.method != subscription.descriptor.notificationMethod) return false

        // the result is only absent while hasResult is false
        @Suppress("UNCHECKED_CAST")
        subscription.deliver(subscriptionId, fields.result as T)
        return true
    }

    /** Deliver [event] to [subscription], ending the subscription if it was its last. */
    private fun <T : Any> Subscription<T>.deliver(subscriptionId: JsonPrimitive, event: T) {
        stream.offer(event)
        if (descriptor.isTerminal(event)) {
            // The server has already removed this one-shot subscription. Remove it before closing the
            // stream so the close callback neither unsubscribes nor resurrects it on reconnect.
            requestIdToSubscription.remove(requestId)
            serverIdToSubscription.remove(subscriptionId)
            stream.close()
        }
    }

    /**
     * Signal to close WS connection.
     */
    override fun close() {
        LOG.inf { "Requesting to close WebSocket" }

        stopping.value = true
        signalEvent()

        processorScopeJob.cancel()
        wsScope.cancel()
        client.close()
    }

    override suspend fun requestBatch(batch: BatchRpcRequest): Boolean {
        if (batch.isEmpty) {
            return true
        }

        // encoded here, so a parameter that can't be encoded fails this batch instead of the processing loop
        val params = batch.encodeParams()
        val request = PendingBatchRequest(batch, params, CompletableDeferred())

        batchRequestQueue.enqueue(request)
        signalEvent()
        return request.response.await()
    }

    override suspend fun <T> request(
        method: String,
        params: RpcParams,
        resultDeserializer: DeserializationStrategy<T>,
    ): Result<T, RpcError> {
        val request = PendingRequest(
            method,
            // encoded here, so a parameter that can't be encoded fails this call instead of the processing loop
            params.encode(),
            resultDeserializer,
            CompletableDeferred(),
        )

        requestQueue.enqueue(request)
        signalEvent()
        return request.response.await()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override suspend fun <T : Any> subscribe(
        params: RpcParams,
        resultDeserializer: DeserializationStrategy<T>,
    ): Result<ChannelReceiver<T>, RpcError> {
        val descriptor = subscriptionDescriptor.resolve(params)
        val request = PendingSubscriptionRequest(
            descriptor,
            // encoded here, so a parameter that can't be encoded fails this call instead of the processing loop, and
            // kept to resubscribe with after a reconnect
            descriptor.params.encode(),
            resultDeserializer,
            CompletableDeferred(),
        )

        subscriptionQueue.enqueue(request)
        signalEvent()
        return try {
            request.response.await()
        } catch (e: kotlinx.coroutines.CancellationException) {
            request.response.cancel()
            // Cancellation can race a successful response. A late response closes its stream above;
            // an already-completed response must be closed here instead.
            if (!request.response.isCancelled) request.response.getCompleted().onSuccess { it.close() }
            throw e
        }
    }

    private class PendingRequest<T>(
        val method: String,
        // the encoded params, the UTF-8 text of their JSON array
        val params: ByteArray,
        val resultDeserializer: DeserializationStrategy<T>,
        val response: CompletableDeferred<Result<T, RpcError>>,
    ) : ExpiringRequest() {
        override fun expireRequest() {
            response.complete(HttpClient.ERROR_CALL_TIMEOUT)
        }
    }

    private data class PendingBatchRequest(
        val request: BatchRpcRequest,
        // the encoded params of each call in request.requests, each the UTF-8 text of its JSON array
        val params: List<ByteArray>,
        val response: CompletableDeferred<Boolean>,
    ) : ExpiringRequest() {
        override fun expireRequest() {
            for (i in request.responses.indices) {
                request.complete(i, HttpClient.ERROR_CALL_TIMEOUT)
            }
            response.complete(false)
        }
    }

    private class PendingSubscriptionRequest<T : Any>(
        val descriptor: SubscriptionDescriptor.Resolved,
        // descriptor.params, encoded as the UTF-8 text of a JSON array
        val params: ByteArray,
        val resultDeserializer: DeserializationStrategy<T>,
        val response: CompletableDeferred<Result<ChannelReceiver<T>, RpcError>>,
    ) : ExpiringRequest() {
        override fun expireRequest() {
            response.complete(HttpClient.ERROR_CALL_TIMEOUT)
        }
    }

    private abstract class ExpiringRequest {
        private val initiated = TimeSource.Monotonic.markNow()

        fun expireIfTimedOut(duration: Duration): Boolean {
            if (initiated.elapsedNow() > duration) {
                expireRequest()
                return true
            }
            return false
        }

        abstract fun expireRequest()
    }

    companion object {
        /**
         * How long the processor parks after a failed reconnect attempt before trying again.
         *
         * Tests that drive a reconnect have to allow more than this, otherwise they race the wait they depend on.
         */
        internal val RECONNECT_BACKOFF = 2.seconds

        /** Upper bound on how long the processor sleeps when every queue is empty. */
        private val IDLE_POLL_INTERVAL = 1.seconds
    }

    private class Subscription<T : Any>(
        val requestId: Long,
        var serverId: kotlinx.serialization.json.JsonPrimitive,
        val descriptor: SubscriptionDescriptor.Resolved,
        // descriptor.params as encoded at subscribe time, which resubscribing sends again
        val params: ByteArray,
        val closed: kotlinx.atomicfu.AtomicBoolean,
        val resultDeserializer: DeserializationStrategy<T>,
        val stream: Channel<T>,
    ) {
        var awaitingResubscribe = false

        /** Reads this subscription's notifications straight into its events. */
        val notificationDeserializer = RpcNotificationDeserializer(resultDeserializer)
    }
}
