package io.ethers.providers.types

import io.channels.core.Channel
import io.channels.core.ChannelFunction
import io.channels.core.ChannelPredicate
import io.channels.core.ChannelReceiver
import io.channels.core.QueueChannel
import io.channels.core.blocking.NotificationHandle
import io.ethers.core.asTypeOrNull
import io.ethers.core.isFailure
import io.ethers.logger.dbg
import io.ethers.logger.err
import io.ethers.logger.getLogger
import io.ethers.logger.inf
import io.ethers.providers.RpcError
import io.ethers.providers.asyncDispatcher
import io.ethers.providers.middleware.Middleware
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encoding.Decoder
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val DEFAULT_POLLER_INTERVAL = 7.seconds

/**
 * A poller that periodically fetches new filter values via `eth_getFilterChanges` RPC call. Polling interval
 * can be adjusted via [withInterval] method.
 *
 * A failed poll is retried at the next interval. The poller closes if the filter no longer exists, or if the changes
 * can't be decoded: the node returns each change only once, so they would otherwise be lost unnoticed.
 * */
class FilterPoller<T : Any> private constructor(
    private val poller: Poller<*>,
    private val channel: ChannelReceiver<T>,
) : ChannelReceiver<T> {
    constructor(
        id: String,
        provider: Middleware,
        deserializer: DeserializationStrategy<List<T>>,
    ) : this(id, provider, deserializer, QueueChannel.spscUnbounded<T> { })

    private constructor(
        id: String,
        provider: Middleware,
        deserializer: DeserializationStrategy<List<T>>,
        channel: Channel<T>,
    ) : this(Poller(id, provider, deserializer, channel), channel)

    /**
     * Set polling interval. Default is 7 seconds.
     * */
    fun withInterval(interval: Duration): FilterPoller<T> {
        poller.interval = interval
        return this
    }

    override val notificationHandle: NotificationHandle
        get() = channel.notificationHandle

    override fun poll(): T? {
        return channel.poll()
    }

    override val isClosed: Boolean
        get() = channel.isClosed

    override val size: Int
        get() = channel.size

    override fun close() {
        channel.close()
    }

    override fun <R : Any> map(mapper: ChannelFunction<in T, R>): FilterPoller<R> {
        return FilterPoller<R>(poller, channel.map(mapper))
    }

    override fun <R : Any> mapNotNull(mapper: ChannelFunction<in T, R?>): FilterPoller<R> {
        return FilterPoller<R>(poller, channel.mapNotNull(mapper))
    }

    override fun filter(predicate: ChannelPredicate<in T>): FilterPoller<T> {
        return FilterPoller(poller, channel.filter(predicate))
    }

    /**
     * Initialize a polling coroutine that will poll the filter for changes every [interval] seconds.
     *
     * When the [close] method is called, the polling coroutine will be stopped and the filter will be uninstalled
     * on the host.
     * */
    private class Poller<T : Any>(
        private val id: String,
        private val provider: Middleware,
        private val deserializer: DeserializationStrategy<List<T>>,
        private val channel: Channel<T>,
    ) {
        private val LOG = getLogger()

        var interval: Duration = DEFAULT_POLLER_INTERVAL

        init {
            LOG.dbg { "Initializing poller for filter ID: $id" }

            CoroutineScope(asyncDispatcher).launch(CoroutineName("FilterPoller-$id")) {
                val changesDeserializer = FailureTrackingDeserializer(deserializer)
                val getChangesCall = RpcCall(provider.client, "eth_getFilterChanges", rpcParams(id), changesDeserializer)

                var filterExists = true
                while (!channel.isClosed) {
                    changesDeserializer.failed = false
                    val response = getChangesCall.send()
                    if (response.isFailure()) {
                        LOG.err { "Error polling filter '$id': ${response.error}" }

                        // The filters persist on the node for some time if there were no polling requests made to it.
                        // In case the connection drops, the filter will keep accumulating changes on the node and will
                        // return all of them at the next polling request. If the filter is not found, it means it has
                        // expired, and we should stop polling it.

                        val error = response.error.asTypeOrNull<RpcError>()
                        if (error?.message?.contains("filter not found") == true) {
                            LOG.err { "Filter '$id' expired, stopping polling coroutine and unsubscribing" }

                            // need to unsubscribe via stream so its loop gets terminated
                            channel.close()
                            filterExists = false
                            break
                        }

                        if (changesDeserializer.failed) {
                            LOG.err { "Changes of filter '$id' can't be decoded, stopping polling coroutine and unsubscribing" }
                            channel.close()
                            break
                        }
                    } else {
                        val result = response.unwrap()
                        for (i in result.indices) {
                            channel.offer(result[i])
                        }
                    }

                    delay(interval)
                }

                if (filterExists) {
                    val uninstallCall = RpcCall(
                        provider.client,
                        "eth_uninstallFilter",
                        rpcParams(id),
                        Boolean.serializer(),
                    )

                    val response = uninstallCall.send()
                    if (response.isFailure()) {
                        LOG.err { "Error uninstalling filter '$id': ${response.error}" }
                    } else {
                        LOG.inf { "Uninstalled filter '$id'" }
                    }
                }
            }
        }
    }

    /**
     * Records whether [delegate] failed to decode a value, which the error of a failed call does not tell apart from
     * a failure to reach the node. A null is not recorded, since it can accompany an error sent by the node.
     */
    private class FailureTrackingDeserializer<T>(private val delegate: DeserializationStrategy<T>) : DeserializationStrategy<T> {
        override val descriptor get() = delegate.descriptor

        @Volatile
        var failed = false

        @OptIn(ExperimentalSerializationApi::class)
        override fun deserialize(decoder: Decoder): T {
            val isNull = !decoder.decodeNotNullMark()
            try {
                return delegate.deserialize(decoder)
            } catch (e: Exception) {
                if (!isNull) failed = true
                throw e
            }
        }
    }
}
