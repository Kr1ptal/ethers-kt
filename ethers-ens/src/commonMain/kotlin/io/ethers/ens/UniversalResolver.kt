@file:Suppress("UNCHECKED_CAST", "FunctionName", "PropertyName", "RedundantVisibilityModifier", "RemoveRedundantQualifierName", "LocalVariableName", "unused")

package io.ethers.ens

import io.ethers.abi.AbiContract
import io.ethers.abi.AbiFunction
import io.ethers.abi.AbiType
import io.ethers.abi.call.ReadFunctionCall
import io.ethers.abi.error.ContractErrorDecodingError
import io.ethers.abi.error.CustomContractError
import io.ethers.abi.error.CustomErrorFactory
import io.ethers.abi.error.CustomErrorFactoryResolver
import io.ethers.core.Result
import io.ethers.core.types.Address
import io.ethers.core.types.Bytes
import io.ethers.providers.middleware.Middleware
import io.github.artificialpb.bignum.BigInteger
import kotlin.jvm.JvmField
import kotlin.jvm.JvmStatic

public class UniversalResolver(
    provider: Middleware,
    address: Address,
) : AbiContract(provider, address) {
    /**
     * Call contract function
     *
     * Selector: `0xa1cbcbaf`
     *
     * Signature:
     * ```solidity
     *     function findResolver(bytes name) external returns (address resolver, bytes32 node, uint256 offset);
     * ```
     */
    public fun findResolver(name: Bytes): ReadFunctionCall<UniversalResolver.FindResolverResult> = ReadFunctionCall(this.provider, this.address, FUNCTION_FIND_RESOLVER.encodeCall(listOf<Any>(name))) {
        val data = FUNCTION_FIND_RESOLVER.decodeResponse(it)
        UniversalResolver.FindResolverResult(data[0] as io.ethers.core.types.Address, data[1] as io.ethers.core.types.Bytes, data[2] as io.github.artificialpb.bignum.BigInteger)
    }

    /**
     * Call contract function
     *
     * Selector: `0x9061b923`
     *
     * Signature:
     * ```solidity
     *     function resolve(bytes name, bytes data) external returns (bytes result, address resolver);
     * ```
     */
    public fun resolve(name: Bytes, `data`: Bytes): ReadFunctionCall<UniversalResolver.ResolveResult> = ReadFunctionCall(this.provider, this.address, FUNCTION_RESOLVE.encodeCall(listOf<Any>(name, `data`))) {
        val data = FUNCTION_RESOLVE.decodeResponse(it)
        UniversalResolver.ResolveResult(data[0] as io.ethers.core.types.Bytes, data[1] as io.ethers.core.types.Address)
    }

    public data class FindResolverResult(
        public val resolver: Address,
        public val node: Bytes,
        public val offset: BigInteger,
    )

    public data class ResolveResult(
        public val result: Bytes,
        public val resolver: Address,
    )

    public sealed class Error : CustomContractError()

    /**
     * Contract error
     *
     * Selector: `0x77209fe8`
     *
     * Signature:
     * ```solidity
     *     error ResolverNotFound(bytes name);
     * ```
     */
    public data class ResolverNotFound(
        public val name: Bytes,
    ) : UniversalResolver.Error() {
        public companion object : CustomErrorFactory<ResolverNotFound> {
            @JvmStatic
            override val abi: AbiFunction =
                AbiFunction("ResolverNotFound", listOf(AbiType.Bytes), emptyList())

            @JvmStatic
            override fun decode(`data`: List<Any>): ResolverNotFound = ResolverNotFound(data[0] as io.ethers.core.types.Bytes)
        }
    }

    /**
     * Contract error
     *
     * Selector: `0x1e9535f2`
     *
     * Signature:
     * ```solidity
     *     error ResolverNotContract(bytes name, address resolver);
     * ```
     */
    public data class ResolverNotContract(
        public val name: Bytes,
        public val resolver: Address,
    ) : UniversalResolver.Error() {
        public companion object : CustomErrorFactory<ResolverNotContract> {
            @JvmStatic
            override val abi: AbiFunction =
                AbiFunction("ResolverNotContract", listOf(AbiType.Bytes, AbiType.Address), emptyList())

            @JvmStatic
            override fun decode(`data`: List<Any>): ResolverNotContract = ResolverNotContract(data[0] as io.ethers.core.types.Bytes, data[1] as io.ethers.core.types.Address)
        }
    }

    /**
     * Contract error
     *
     * Selector: `0x7b1c461b`
     *
     * Signature:
     * ```solidity
     *     error UnsupportedResolverProfile(bytes4 selector);
     * ```
     */
    public data class UnsupportedResolverProfile(
        public val selector: Bytes,
    ) : UniversalResolver.Error() {
        public companion object : CustomErrorFactory<UnsupportedResolverProfile> {
            @JvmStatic
            override val abi: AbiFunction =
                AbiFunction("UnsupportedResolverProfile", listOf(AbiType.FixedBytes(4)), emptyList())

            @JvmStatic
            override fun decode(`data`: List<Any>): UnsupportedResolverProfile = UnsupportedResolverProfile(data[0] as io.ethers.core.types.Bytes)
        }
    }

    /**
     * Contract error
     *
     * Selector: `0x95c0c752`
     *
     * Signature:
     * ```solidity
     *     error ResolverError(bytes errorData);
     * ```
     */
    public data class ResolverError(
        public val errorData: Bytes,
    ) : UniversalResolver.Error() {
        public companion object : CustomErrorFactory<ResolverError> {
            @JvmStatic
            override val abi: AbiFunction =
                AbiFunction("ResolverError", listOf(AbiType.Bytes), emptyList())

            @JvmStatic
            override fun decode(`data`: List<Any>): ResolverError = ResolverError(data[0] as io.ethers.core.types.Bytes)
        }
    }

    /**
     * Contract error
     *
     * Selector: `0x01800152`
     *
     * Signature:
     * ```solidity
     *     error HttpError(uint16 status, string message);
     * ```
     */
    public data class HttpError(
        public val status: BigInteger,
        public val _message: String,
    ) : UniversalResolver.Error() {
        public companion object : CustomErrorFactory<HttpError> {
            @JvmStatic
            override val abi: AbiFunction =
                AbiFunction("HttpError", listOf(AbiType.UInt(16), AbiType.String), emptyList())

            @JvmStatic
            override fun decode(`data`: List<Any>): HttpError = HttpError(data[0] as io.github.artificialpb.bignum.BigInteger, data[1] as kotlin.String)
        }
    }

    public companion object {
        @JvmField
        public val ERRORS: List<CustomErrorFactory<out UniversalResolver.Error>> =
            listOf(ResolverNotFound, ResolverNotContract, UnsupportedResolverProfile, ResolverError, HttpError)

        @JvmField
        public val FUNCTION_FIND_RESOLVER: AbiFunction =
            AbiFunction("findResolver", listOf(AbiType.Bytes), listOf(AbiType.Address, AbiType.FixedBytes(32), AbiType.UInt(256)))

        @JvmField
        public val FUNCTION_RESOLVE: AbiFunction =
            AbiFunction("resolve", listOf(AbiType.Bytes, AbiType.Bytes), listOf(AbiType.Bytes, AbiType.Address))

        init {
            CustomErrorFactoryResolver.addFactories(ERRORS)
        }

        @JvmStatic
        public fun decodeErrorOrNull(error: Bytes): UniversalResolver.Error? {
            for (err in ERRORS) {
                return err.decodeOrNull(error) ?: continue
            }
            return null
        }

        @JvmStatic
        public fun tryDecodeError(error: Bytes): Result<UniversalResolver.Error, ContractErrorDecodingError> {
            for (err in ERRORS) {
                when (val decoded = err.tryDecode(error)) {
                    is Result.Success -> return Result.success(decoded.value)
                    is Result.Failure -> {
                        if (decoded.error !is ContractErrorDecodingError.NoMatchingError) {
                            return Result.failure(decoded.error)
                        }
                    }
                }
            }
            return Result.failure(ContractErrorDecodingError.NoMatchingError(error, ERRORS.map { it.abi }))
        }
    }
}
