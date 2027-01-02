package io.ethers.ens

import io.ethers.abi.AbiCodec
import io.ethers.abi.AbiFunction
import io.ethers.abi.AbiType
import io.ethers.abi.error.RevertError
import io.ethers.core.types.Address
import io.ethers.core.types.Bytes
import io.github.artificialpb.bignum.bigIntegerOf
import kotlin.reflect.KClass

/**
 * ABI of the batch gateway protocol ([ENSIP-21](https://docs.ens.domains/ensip/21)), which packs several CCIP-Read
 * lookups into one. A contract that lists [LOCAL_URL] accepts a batch that the client has executed by itself.
 */
internal object BatchGateway {
    const val LOCAL_URL = "x-batch-gateway:true"

    private val HTTP_ERROR = AbiFunction("HttpError", listOf(AbiType.UInt(16), AbiType.String), emptyList())

    @Suppress("UNCHECKED_CAST")
    private val REQUEST_TYPE = AbiType.Tuple(
        List::class as KClass<List<Any>>,
        { it },
        listOf(AbiType.Address, AbiType.Array(AbiType.String), AbiType.Bytes),
    )

    val FUNCTION_QUERY = AbiFunction(
        "query",
        listOf(AbiType.Array(REQUEST_TYPE)),
        listOf(AbiType.Array(AbiType.Bool), AbiType.Array(AbiType.Bytes)),
    )

    class Request(val sender: Address, val urls: List<String>, val data: Bytes)

    /**
     * Decode the requests of a `query` call.
     *
     * @throws Exception if [callData] is not a valid call.
     */
    @Suppress("UNCHECKED_CAST")
    fun decodeQuery(callData: Bytes): List<Request> {
        require(callData.startsWith(FUNCTION_QUERY.selector)) { "Not a batch gateway query" }

        val requests = FUNCTION_QUERY.decodeCall(callData)[0] as List<List<Any>>
        return requests.map { Request(it[0] as Address, it[1] as List<String>, it[2] as Bytes) }
    }

    /**
     * Encode a failed request: `HttpError(uint16,string)` if the gateway answered with [status], else `Error(string)`.
     */
    fun encodeFailure(status: Int?, message: String): Bytes {
        if (status == null) return RevertError.FUNCTION.encodeCall(listOf(message))
        return HTTP_ERROR.encodeCall(listOf(bigIntegerOf(status), message))
    }

    fun encodeResponse(failures: List<Boolean>, responses: List<Bytes>): Bytes {
        return Bytes(AbiCodec.encode(FUNCTION_QUERY.outputs, listOf(failures, responses)))
    }
}
