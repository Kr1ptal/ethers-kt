package io.ethers.providers.types

import io.channels.core.ChannelReceiver
import io.ethers.core.Kotlinx
import io.ethers.core.Result
import io.ethers.core.failure
import io.ethers.core.success
import io.ethers.providers.JsonRpcClient
import io.ethers.providers.Provider
import io.ethers.providers.RpcError
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class FilterPollerTest : FunSpec({
    fun poller(client: JsonRpcClient): FilterPoller<Long> = FilterPoller("0x1", Provider(client, 1L), ListSerializer(Long.serializer())).withInterval(10.milliseconds)

    test("changes that can't be decoded close the poller and uninstall the filter") {
        val client = PollClient("[1]", "[2,{}]", "[3]")
        val poller = poller(client)

        withTimeout(WINDOW) {
            poller.receive() shouldBe 1L
            poller.receive() shouldBe null
            client.uninstalled.receive() shouldBe Unit
        }
        poller.isClosed shouldBe true
    }

    test("a poll that fails without changes to decode is retried") {
        // null stands for a node that can't be reached, and a null result for an error sent along with one
        val client = PollClient(null, "null", "[1]")
        val poller = poller(client)

        withTimeout(WINDOW) { poller.receive() shouldBe 1L }
        poller.isClosed shouldBe false
        poller.close()
        withTimeout(WINDOW) { client.uninstalled.receive() }
    }
})

/** The default interval of 7 seconds can apply to the first wait, before the test shortens it. */
private val WINDOW = 30.seconds

/** Answers each poll with the next of [polls], failing it if that is null, then with no changes. */
private class PollClient(vararg polls: String?) : JsonRpcClient {
    private val polls = ArrayDeque(polls.toList())
    val uninstalled = Channel<Unit>(Channel.UNLIMITED)

    override suspend fun <T> request(method: String, params: RpcParams, resultDeserializer: DeserializationStrategy<T>): Result<T, RpcError> {
        val text = if (method == "eth_getFilterChanges") {
            if (polls.isEmpty()) "[]" else polls.removeFirst()
        } else {
            uninstalled.trySend(Unit)
            "true"
        }
        if (text == null) return failure(RpcError(RpcError.CODE_CALL_FAILED, "connection refused"))
        return try {
            success(Kotlinx.DEFAULT.decodeFromString(resultDeserializer, text))
        } catch (e: Exception) {
            failure(RpcError(RpcError.CODE_CALL_FAILED, e.message ?: "call failed", null, e))
        }
    }

    override suspend fun requestBatch(batch: BatchRpcRequest): Boolean = false

    override suspend fun <T : Any> subscribe(params: RpcParams, resultDeserializer: DeserializationStrategy<T>): Result<ChannelReceiver<T>, RpcError> = failure(RpcError(RpcError.CODE_METHOD_NOT_FOUND, "unsupported"))

    override fun close() = Unit
}
