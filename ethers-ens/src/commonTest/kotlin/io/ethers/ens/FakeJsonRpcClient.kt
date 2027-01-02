package io.ethers.ens

import io.channels.core.ChannelReceiver
import io.ethers.abi.AbiCodec
import io.ethers.abi.AbiType
import io.ethers.core.Kotlinx
import io.ethers.core.Result
import io.ethers.core.failure
import io.ethers.core.success
import io.ethers.core.types.Address
import io.ethers.core.types.Bytes
import io.ethers.core.types.CallRequest
import io.ethers.providers.JsonRpcClient
import io.ethers.providers.RpcError
import io.ethers.providers.types.BatchRpcRequest
import io.ethers.providers.types.RpcParams
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.JsonPrimitive

/**
 * A [JsonRpcClient] that answers from a queued script instead of the network, and records every request it saw.
 *
 * Responses are queued per method and consumed in FIFO order, which is what ENS resolution needs: it issues several
 * `eth_call` requests that are only distinguishable by their order.
 * */
class FakeJsonRpcClient : JsonRpcClient {
    private val queued = HashMap<String, ArrayDeque<Result<String, RpcError>>>()
    private val handlers = ArrayList<(String, List<Any?>) -> Result<String, RpcError>?>()
    private val recorded = ArrayList<RecordedRequest>()

    val requests: List<RecordedRequest> get() = recorded

    class RecordedRequest(val method: String, val params: List<Any?>)

    /**
     * Queue the raw JSON `result` payload returned for the next [method] request.
     * */
    fun enqueue(method: String, resultJson: String) = apply {
        queued.getOrPut(method) { ArrayDeque() }.addLast(success(resultJson))
    }

    /**
     * Queue a revert with [data] for the next `eth_call` request.
     * */
    fun enqueueRevert(data: Bytes) = apply {
        queued.getOrPut("eth_call") { ArrayDeque() }.addLast(revert(data))
    }

    /**
     * Register a content-based responder, consulted before the [enqueue] queue. Returning null defers to the
     * next handler, and then to the queue.
     *
     * Unlike [enqueue], a handler does not depend on the order requests arrive in, which is what concurrent
     * resolution needs: several names resolving at once interleave their `eth_call`s arbitrarily.
     * */
    fun handle(handler: (method: String, params: List<Any?>) -> Result<String, RpcError>?) = apply { handlers.add(handler) }

    override suspend fun <T> request(
        method: String,
        params: RpcParams,
        resultDeserializer: DeserializationStrategy<T>,
    ): Result<T, RpcError> {
        val paramList = params.toList()
        recorded.add(RecordedRequest(method, paramList))

        val handled = handlers.firstNotNullOfOrNull { it(method, paramList) }
        val next = handled ?: queued[method]?.removeFirstOrNull() ?: return failure(
            RpcError(RpcError.CODE_INTERNAL_ERROR, "FakeJsonRpcClient: no queued response for '$method'"),
        )

        return next.map { Kotlinx.DEFAULT.decodeFromString(resultDeserializer, it) }
    }

    override suspend fun requestBatch(batch: BatchRpcRequest): Boolean {
        throw UnsupportedOperationException("FakeJsonRpcClient does not support batching")
    }

    override suspend fun <T : Any> subscribe(
        params: RpcParams,
        resultDeserializer: DeserializationStrategy<T>,
    ): Result<ChannelReceiver<T>, RpcError> {
        return failure(RpcError(RpcError.CODE_METHOD_NOT_FOUND, "FakeJsonRpcClient does not support subscriptions"))
    }

    override fun close() = Unit
}

/** Error of an `eth_call` that reverted with [data]. */
fun revert(data: Bytes): Result<String, RpcError> {
    return failure(RpcError(RpcError.CODE_EXECUTION_ERROR, "execution reverted", JsonPrimitive(data.toString())))
}

/** ABI-encoded `true`, as returned by `supportsInterface`. */
const val ABI_TRUE = "0x0000000000000000000000000000000000000000000000000000000000000001"

/** ABI-encoded `false`, as returned by `supportsInterface`. */
const val ABI_FALSE = "0x0000000000000000000000000000000000000000000000000000000000000000"

/** Left-pad [address] to a full 32-byte ABI word. */
fun abiWord(address: Address): String = "0x" + "0".repeat(24) + address.toString().removePrefix("0x")

fun abiString(value: String): Bytes = Bytes(AbiCodec.encode(AbiType.String, value))

/** Address of the Universal Resolver, the entry point for names on mainnet and Sepolia. */
val UNIVERSAL_RESOLVER = Address("0xeEeEEEeE14D718C2B47D9923Deab1335E144EeEe")

/** Raw JSON result of `resolve(bytes,bytes)` of the Universal Resolver. */
fun universalResolverResult(resolver: Address, record: Bytes): String {
    return "\"" + UniversalResolver.FUNCTION_RESOLVE.encodeResponse(listOf(record, resolver)) + "\""
}

/** Queue the `eth_call` response of the Universal Resolver, when [resolver] returns [record]. */
fun FakeJsonRpcClient.enqueueResolution(resolver: Address, record: Bytes) = apply {
    enqueue("eth_call", universalResolverResult(resolver, record))
}

/** Queue the one `eth_call` response that [EnsResolver.resolveAddress] needs with the Universal Resolver. */
fun FakeJsonRpcClient.enqueueAddressResolution(resolver: Address, resolved: Address) = apply {
    enqueueResolution(resolver, Bytes(abiWord(resolved)))
}

/**
 * Queue the four `eth_call` responses a non-wildcard [EnsResolver.resolveAddress] performs with the ENSv1 registry:
 * registry lookup, ENSIP-10 support probe, `addr(bytes32)` support probe, and the address itself.
 * */
fun FakeJsonRpcClient.enqueueRegistryAddressResolution(resolver: Address, resolved: Address) = apply {
    enqueue("eth_call", "\"${abiWord(resolver)}\"")
    enqueue("eth_call", "\"$ABI_FALSE\"")
    enqueue("eth_call", "\"$ABI_TRUE\"")
    enqueue("eth_call", "\"${abiWord(resolved)}\"")
}

/**
 * Serve ENS resolution for [names] by inspecting each `eth_call`'s calldata rather than its arrival order, so
 * any number of names can resolve concurrently and interleave freely.
 *
 * The Universal Resolver reports a name that is not in [names] as having no resolver.
 * */
fun FakeJsonRpcClient.serveEnsNames(resolver: Address, vararg names: Pair<String, Address>) = apply {
    val byDnsName = names.associate { (name, address) -> NameHash.dnsEncode(name) to address }

    handle { method, params ->
        val call = params.firstOrNull() as? CallRequest
        if (method != "eth_call" || call?.to != UNIVERSAL_RESOLVER) return@handle null

        val dnsName = UniversalResolver.FUNCTION_RESOLVE.decodeCall(call.data!!)[0] as Bytes
        when (val address = byDnsName[dnsName]) {
            null -> revert(UniversalResolver.ResolverNotFound.abi.encodeCall(listOf(dnsName)))
            else -> success(universalResolverResult(resolver, Bytes(abiWord(address))))
        }
    }
}
