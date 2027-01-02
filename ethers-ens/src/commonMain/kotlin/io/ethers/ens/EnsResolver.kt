package io.ethers.ens

import io.ethers.abi.AbiCodec
import io.ethers.abi.AbiFunction
import io.ethers.abi.AbiType
import io.ethers.abi.error.ContractError
import io.ethers.abi.error.DecodingError
import io.ethers.core.FastHex
import io.ethers.core.Kotlinx
import io.ethers.core.Result
import io.ethers.core.ThrowableError
import io.ethers.core.asTypeOrNull
import io.ethers.core.failure
import io.ethers.core.isFailure
import io.ethers.core.success
import io.ethers.core.types.Address
import io.ethers.core.types.BlockId
import io.ethers.core.types.Bytes
import io.ethers.core.types.CallRequest
import io.ethers.core.types.Hash
import io.ethers.core.unwrapOrReturn
import io.ethers.ens.EnsResolver.Companion.IPFS_GATEWAY
import io.ethers.logger.err
import io.ethers.logger.getLogger
import io.ethers.logger.wrn
import io.ethers.providers.RpcClientConfig
import io.ethers.providers.RpcError
import io.ethers.providers.middleware.Middleware
import io.ethers.providers.types.RpcRequest
import io.ethers.providers.types.SuppliedRpcRequest
import io.github.artificialpb.bignum.BigInteger
import io.github.artificialpb.bignum.bigIntegerOf
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlin.jvm.JvmOverloads
import io.ktor.client.HttpClient as KtorHttpClient

/**
 * Resolves ENS names, reverse records, text records and avatars.
 *
 * On Ethereum mainnet and Sepolia, names resolve through the
 * [Universal Resolver](https://docs.ens.domains/resolvers/universal), which finds names of both ENSv1 and ENSv2. On other
 * chains, and with a [registryAddress] other than the official registry of the chain, they resolve through the ENSv1
 * registry at that address, unless a Universal Resolver is passed explicitly.
 *
 * @param registryAddress address of the ENSv1 registry.
 * @param universalResolverAddress address of the Universal Resolver, for example on a mainnet fork with another chain id.
 * It has to cover the names of [registryAddress], which is used if there is no contract at the address. Null to always
 * resolve through the registry.
 */
class EnsResolver @JvmOverloads constructor(
    val provider: Middleware,
    private val registryAddress: Address,
    universalResolverAddress: Address?,
    private val ccipLookupLimit: Int = 4,
    private val httpClient: KtorHttpClient = RpcClientConfig().client!!,
    private val cache: EnsNameCache = EnsNameCache(),
) {
    private val LOG = getLogger()
    private val registryContract = EnsRegistry(provider, registryAddress)

    // null if names have to be resolved through the registry
    private val universalResolver = universalResolverAddress?.let { UniversalResolver(provider, it) }

    /**
     * Uses the Universal Resolver if [registryAddress] is the official registry of a chain that has one.
     */
    @JvmOverloads
    constructor(
        provider: Middleware,
        registryAddress: Address,
        ccipLookupLimit: Int = 4,
        httpClient: KtorHttpClient = RpcClientConfig().client!!,
        cache: EnsNameCache = EnsNameCache(),
    ) : this(
        provider,
        registryAddress,
        getUniversalResolverAddress(provider.chainId).takeIf { registryAddress == getRegistryAddress(provider.chainId) },
        ccipLookupLimit,
        httpClient,
        cache,
    )

    @JvmOverloads
    constructor(
        provider: Middleware,
        ccipLookupLimit: Int = 4,
        client: KtorHttpClient = RpcClientConfig().client!!,
        cache: EnsNameCache = EnsNameCache(),
    ) : this(
        provider,
        getRegistryAddressOrThrow(provider.chainId),
        ccipLookupLimit,
        client,
        cache,
    )

    /**
     * Resolve ENS name to [Address], as per [specification](https://docs.ens.domains/dapp-developer-guide/resolving-names).
     *
     * Additional support for:
     * - [Wildcard resolution](https://docs.ens.domains/ens-improvement-proposals/ensip-10-wildcard-resolution)
     * - [Offchain metadata](https://docs.ens.domains/ens-improvement-proposals/ensip-16-offchain-metadata)
     *
     * Through the Universal Resolver, a name that resolves to the zero address fails with [Error.UnknownEnsName].
     */
    fun resolveAddress(ensName: String): RpcRequest<Address, Error> = SuppliedRpcRequest {
        resolveAddressInternal(ensName)
    }

    private suspend fun resolveAddressInternal(ensName: String): Result<Address, Error> {
        cache.get(ensName)?.let { return success(it) }

        return resolveWithParameters(
            ensName,
            ExtendedResolver.FUNCTION_ADDR,
        ).andThen { decodeRecord(AbiType.Address, it) }
            .andThen { address ->
                cache.put(ensName, address)
                success(address)
            }
    }

    /**
     * Resolve ENS name to a text record associated with a [key], as per [specification](https://docs.ens.domains/ens-improvement-proposals/ensip-5-text-records).
     */
    fun resolveText(ensName: String, key: String): RpcRequest<String, Error> = SuppliedRpcRequest {
        resolveTextInternal(ensName, key)
    }

    private suspend fun resolveTextInternal(ensName: String, key: String): Result<String, Error> {
        return resolveWithParameters(
            ensName,
            ExtendedResolver.FUNCTION_TEXT,
            listOf(key),
        ).andThen { decodeRecord(AbiType.String, it) }
    }

    /**
     * Reverse ENS name resolution, as per [specification](https://docs.ens.domains/ens-improvement-proposals/ensip-3-reverse-resolution).
     */
    fun resolveEnsName(address: Address): RpcRequest<String, Error> = SuppliedRpcRequest {
        resolveEnsNameInternal(address)
    }

    private suspend fun resolveEnsNameInternal(address: Address): Result<String, Error> {
        // Resolved in two steps, and not with `reverse` of the Universal Resolver, because that does not normalize the
        // name before it verifies it, and so does not find a name that was set in another form.
        val resolvedName = resolveWithParameters(
            reverseAddressEnsName(address),
            ExtendedResolver.FUNCTION_NAME,
        ).andThen { decodeRecord(AbiType.String, it) }

        if (resolvedName.isFailure()) return resolvedName
        val ensName = resolvedName.unwrap()

        // To be certain of reverse lookup ENS name, forward resolution must resolve to the original address
        return resolveAddressInternal(ensName).andThen {
            if (it == address) {
                success(ensName)
            } else {
                failure(Error.IncorrectOwner("True owner of ENS name: $ensName is not the same as provided address: $address"))
            }
        }
    }

    /**
     * Resolve avatar of [ensName], as per
     * [specification](https://docs.ens.domains/ens-improvement-proposals/ensip-12-avatar-text-records).
     */
    fun resolveAvatar(ensName: String): RpcRequest<String, Error> = SuppliedRpcRequest {
        resolveAvatarInternal(ensName)
    }

    private suspend fun resolveAvatarInternal(ensName: String): Result<String, Error> {
        val uriRes = getAvatarUri(ensName)
        if (uriRes.isFailure()) return uriRes

        // Get owner of ens name for NFT ownership validation
        val ensOwnerRes = resolveAddressInternal(ensName)
        if (ensOwnerRes.isFailure()) return ensOwnerRes

        return matchAvatarUri(uriRes.unwrap(), ensOwnerRes.unwrap())
    }

    /**
     * Resolve avatar of [address], as per
     * [specification](https://docs.ens.domains/ens-improvement-proposals/ensip-12-avatar-text-records).
     */
    fun resolveAvatar(address: Address): RpcRequest<String, Error> = SuppliedRpcRequest {
        resolveAvatarInternal(address)
    }

    private suspend fun resolveAvatarInternal(address: Address): Result<String, Error> {
        val uriRes = getAvatarUri(address)
        if (uriRes.isFailure()) return uriRes

        return matchAvatarUri(uriRes.unwrap(), address)
    }

    /**
     * Get the balance of the account [ensName] resolves to, at [blockId].
     * */
    fun getBalance(ensName: String, blockId: BlockId): RpcRequest<BigInteger, Error> = SuppliedRpcRequest {
        val address = resolveAddressInternal(ensName).unwrapOrReturn { return@SuppliedRpcRequest failure(it) }
        provider.getBalance(address, blockId).send().mapError { Error.RpcCallFailed("eth_getBalance", it) }
    }

    /**
     * Get the deployed code of the account [ensName] resolves to, at [blockId].
     * */
    fun getCode(ensName: String, blockId: BlockId): RpcRequest<Bytes, Error> = SuppliedRpcRequest {
        val address = resolveAddressInternal(ensName).unwrapOrReturn { return@SuppliedRpcRequest failure(it) }
        provider.getCode(address, blockId).send().mapError { Error.RpcCallFailed("eth_getCode", it) }
    }

    /**
     * Get the transaction count of the account [ensName] resolves to, at [blockId].
     * */
    fun getTransactionCount(ensName: String, blockId: BlockId): RpcRequest<Long, Error> = SuppliedRpcRequest {
        val address = resolveAddressInternal(ensName).unwrapOrReturn { return@SuppliedRpcRequest failure(it) }
        provider.getTransactionCount(address, blockId).send()
            .mapError { Error.RpcCallFailed("eth_getTransactionCount", it) }
    }

    /**
     * Get the storage value at [key] of the account [ensName] resolves to, at [blockId].
     * */
    fun getStorage(ensName: String, key: Hash, blockId: BlockId): RpcRequest<Hash, Error> = SuppliedRpcRequest {
        val address = resolveAddressInternal(ensName).unwrapOrReturn { return@SuppliedRpcRequest failure(it) }
        provider.getStorage(address, key, blockId).send().mapError { Error.RpcCallFailed("eth_getStorage", it) }
    }

    /**
     * Resolves [ensName] with provided [abiFunction] (eg. addr(bytes32), text(bytes32,string), name(bytes32), ...)
     * and the parameters that follow the name hash.
     */
    private suspend fun resolveWithParameters(
        ensName: String,
        abiFunction: AbiFunction,
        parameters: List<Any> = emptyList(),
    ): Result<Bytes, Error> {
        // Check that ens name is valid
        if (ensName.isBlank() || (ensName.trim().length == 1 && ensName.contains("."))) {
            return failure(Error.EnsNameInvalid)
        }

        val nameHash = runCatching { NameHash.nameHash(ensName) }.unwrapOrReturn {
            return failure(Error.Normalisation(it))
        }

        // nodehash is the first parameter in all resolutions
        val call = abiFunction.encodeCall(listOf(Bytes(nameHash)) + parameters)

        if (universalResolver != null) {
            resolveWithUniversalResolver(universalResolver, ensName, nameHash, abiFunction, call)?.let { return it }
        }

        return resolveWithRegistry(ensName, nameHash, abiFunction, call)
    }

    /**
     * Resolves [ensName] by executing [call] of [abiFunction] through the Universal Resolver. Returns null if it is not
     * deployed, which is the case on a fork of a block before its deployment.
     */
    private suspend fun resolveWithUniversalResolver(
        contract: UniversalResolver,
        ensName: String,
        nameHash: ByteArray,
        abiFunction: AbiFunction,
        call: Bytes,
    ): Result<Bytes, Error>? {
        val dnsName = runCatching { NameHash.dnsEncode(ensName, NameHash.MAX_ENS_LABEL_LENGTH_BYTES) }
            .unwrapOrReturn { return failure(Error.Normalisation(it)) }

        val selector = abiFunction.selector.toString()
        val response = callUniversalResolver(contract, dnsName, call) ?: return null
        val resolved = response.unwrapOrReturn { error ->
            return when (error) {
                is Error -> failure(error)
                is UniversalResolver.ResolverNotFound -> failure(Error.UnknownResolver)
                is UniversalResolver.ResolverNotContract -> failure(Error.UnsupportedSelector(error.resolver, selector))
                is UniversalResolver.UnsupportedResolverProfile -> {
                    val resolver = contract.findResolver(dnsName).call(BlockId.LATEST).send()
                        .map { it.resolver }
                        .unwrapElse(contract.address)
                    failure(Error.UnsupportedSelector(getUnderlyingResolver(resolver, dnsName), selector))
                }

                is UniversalResolver.HttpError -> failure(
                    Error.CcipCallFailed("Received status code: ${error.status} during CCIP call (error: ${error._message})", null),
                )

                is UniversalResolver.ResolverError -> {
                    if (ExtendedResolver.UnreachableName.decodeOrNull(error.errorData) != null) {
                        resolveUnreachable(ensName, nameHash, abiFunction)
                    } else {
                        val cause = ContractError.getOrNull(error.errorData) ?: error
                        failure(Error.FailedToResolve("Resolver of ens name: $ensName returned an error.", cause))
                    }
                }

                else -> failure(Error.FailedToResolve("Failed to resolve ens name: $ensName with the Universal Resolver.", error))
            }
        }

        // the resolver has no function for the selector, and its fallback function does not revert
        if (resolved.result.isEmpty) {
            return failure(Error.UnsupportedSelector(getUnderlyingResolver(resolved.resolver, dnsName), selector))
        }

        if (abiFunction.selector == ExtendedResolver.FUNCTION_ADDR.selector) {
            val address = decodeRecord(AbiType.Address, resolved.result)
            if (address.unwrapOrNull() == Address.ZERO) {
                return failure(
                    Error.UnknownEnsName(
                        getUnderlyingResolver(resolved.resolver, dnsName),
                        FastHex.encodeWithPrefix(nameHash),
                    ),
                )
            }
        }

        return success(resolved.result)
    }

    /**
     * Execute [call] for [dnsName] through the Universal Resolver. Returns null if it is not deployed.
     *
     * The error is an [Error] if offchain resolution failed, a [UniversalResolver.Error] if the contract reverted with
     * one, and an [RpcError] otherwise.
     */
    private suspend fun callUniversalResolver(
        contract: UniversalResolver,
        dnsName: Bytes,
        call: Bytes,
    ): Result<UniversalResolver.ResolveResult, ThrowableError>? {
        val resolveCall = CallRequest {
            to = contract.address
            data = UniversalResolver.FUNCTION_RESOLVE.encodeCall(listOf(dnsName, call))
        }

        val initialResponse = provider.call(resolveCall, BlockId.LATEST).send()
        val lookup = initialResponse.unwrapErrorOrNull()?.revertDataOrNull()?.let { ExtendedResolver.OffchainLookup.decodeOrNull(it) }
        val response: Result<Bytes, ThrowableError> = when (lookup) {
            null -> initialResponse
            else -> resolveOffchain(lookup, contract.address, ccipLookupLimit)
        }

        val data = response.unwrapOrReturn { error ->
            val revert = if (error is Error.CcipCallbackFailed) error.error else error as? RpcError
            return failure(revert?.revertDataOrNull()?.let { UniversalResolver.decodeErrorOrNull(it) } ?: error)
        }

        // a call to an address without code succeeds with no data
        if (data.isEmpty) return null

        return runCatching {
            val decoded = UniversalResolver.FUNCTION_RESOLVE.decodeResponse(data)
            UniversalResolver.ResolveResult(decoded[0] as Bytes, decoded[1] as Address)
        }.fold(
            { success(it) },
            { failure(Error.FailedToResolve("Invalid response of the Universal Resolver.", DecodingError(data, "Unable to decode result", it as? Exception))) },
        )
    }

    /**
     * Names which are not migrated to ENSv2 are resolved by a resolver that calls the ENSv1 one. Returns the latter, or
     * [resolver] if it does not call another one.
     */
    private suspend fun getUnderlyingResolver(resolver: Address, dnsName: Bytes): Address {
        val underlying = ExtendedResolver(provider, resolver).getResolver(dnsName).call(BlockId.LATEST).send()
            .map { it.resolver }
            .unwrapElse(Address.ZERO)
        return if (underlying == Address.ZERO) resolver else underlying
    }

    /**
     * Result for an [ensName] of ENSv1 that no resolver is responsible for: it does not have its own, and the resolver of
     * its closest parent does not support wildcards. Such a name has no records.
     */
    private suspend fun resolveUnreachable(
        ensName: String,
        nameHash: ByteArray,
        abiFunction: AbiFunction,
    ): Result<Bytes, Error> {
        val resolver = getOnchainResolverAddress(ensName).unwrapOrReturn { return failure(it) }

        return when {
            // the name has its own resolver, so it is unreachable because there is no contract at the address
            resolver.ensName == ensName -> failure(Error.UnsupportedSelector(resolver.address, abiFunction.selector.toString()))

            abiFunction.selector == ExtendedResolver.FUNCTION_ADDR.selector ->
                failure(Error.UnknownEnsName(resolver.address, FastHex.encodeWithPrefix(nameHash)))

            // all other records are strings
            else -> success(Bytes(AbiCodec.encode(AbiType.String, "")))
        }
    }

    private fun <T : Any> decodeRecord(type: AbiType<T>, data: Bytes): Result<T, Error> {
        return runCatching { AbiCodec.decode(type, data.asByteArray()) }.fold(
            { success(it) },
            { failure(Error.FailedToResolve("Resolver returned an invalid record.", DecodingError(data, "Unable to decode result", it as? Exception))) },
        )
    }

    /**
     * Resolves [ensName] by executing [call] of [abiFunction] on the resolver found in the ENSv1 registry.
     */
    private suspend fun resolveWithRegistry(
        ensName: String,
        nameHash: ByteArray,
        abiFunction: AbiFunction,
        call: Bytes,
    ): Result<Bytes, Error> {
        val resolverResponse = getOnchainResolver(ensName)
        if (resolverResponse.isFailure()) return resolverResponse

        // Unwrap resolver from RpcResponse and call its addr() function.
        // If RpcResponse is an error, map it to error FailedToResolve.
        val resolver = resolverResponse.unwrap()
        val supportsWildcard =
            resolver.supportsInterface(ENSIP_10_INTERFACE_ID).call(BlockId.LATEST).send()
        if (supportsWildcard.unwrapElse(false)) {
            val dnsEncoded = runCatching { NameHash.dnsEncode(ensName) }.unwrapOrReturn {
                return failure(Error.Normalisation(it))
            }

            val resolveResult = resolver.resolve(dnsEncoded, call)
                .call(BlockId.LATEST)
                .send()

            // try to decode OffchainLookup error
            val resolveLookupRevert =
                resolveResult.unwrapErrorOrNull()?.asTypeOrNull<ExtendedResolver.OffchainLookup>()

            return if (resolveLookupRevert == null) {
                // result is resolved ens name
                resolveResult.mapError {
                    Error.FailedToResolve(
                        "Failed to resolve ens name: $ensName with resolver ${resolver.address}.",
                        it,
                    )
                }
            } else {
                // result is OffchainLookup error
                resolveOffchain(
                    resolveLookupRevert,
                    resolver.address,
                    ccipLookupLimit,
                ).andThen { decodeRecord(AbiType.Bytes, it) }
            }
        } else {
            // Simple ENS name resolution: resolve by calling corresponding resolving function
            // (eg. addr(bytes32), text(bytes32, string)) of resolver directly.

            // Validate that resolver supports abiFunction
            val supportsFunction =
                resolver.supportsInterface(abiFunction.selector).call(BlockId.LATEST).send()

            if (!supportsFunction.unwrapElse(false)) {
                return failure(
                    Error.UnsupportedSelector(
                        resolver.address,
                        abiFunction.selector.toString(),
                    ),
                )
            }

            return provider.call(
                CallRequest {
                    to = resolver.address
                    data = call
                },
                BlockId.LATEST,
            )
                .mapError<Error> { Error.FailedToResolve("Failed to resolve ens name: $ensName with resolver ${resolver.address}.") }
                .andThen {
                    // Return different errors on empty address and failure to resolve
                    // TODO - handle differently
                    val isAddrCall = abiFunction.selector == ExtendedResolver.FUNCTION_ADDR.selector
                    if (isAddrCall && AbiCodec.decode(
                            AbiType.Address,
                            it.asByteArray(),
                        ) == Address.ZERO
                    ) {
                        return@andThen failure(
                            Error.UnknownEnsName(
                                resolver.address,
                                FastHex.encodeWithPrefix(nameHash),
                            ),
                        )
                    }

                    success(it)
                }.send()
        }
    }

    /**
     * Get [ExtendedResolver] for [ensName] using [EnsRegistry] of current chain.
     */
    private suspend fun getOnchainResolver(ensName: String): Result<ExtendedResolver, Error> {
        return getOnchainResolverAddress(ensName).map { ExtendedResolver(provider, it.address) }
    }

    /**
     * Resolver [address] found in [EnsRegistry], which is set on [ensName].
     */
    private class RegistryResolver(val ensName: String, val address: Address)

    /**
     * Get resolver for [ensName], or for its closest parent that has one, from [EnsRegistry].
     */
    private suspend fun getOnchainResolverAddress(ensName: String): Result<RegistryResolver, Error> {
        if (ensName.isEmpty()) {
            return failure(Error.UnknownResolver)
        }

        val nameHash: ByteArray = runCatching { NameHash.nameHash(ensName) }
            .unwrapOrReturn { return failure(Error.Normalisation(it)) }

        val address = registryContract.resolver(Bytes(nameHash))
            .call(BlockId.LATEST)
            .mapError<Error> {
                Error.ResolvingResolver(
                    registryAddress,
                    FastHex.encodeWithPrefix(nameHash),
                )
            }
            .andThen { if (it == Address.ZERO) failure(Error.UnknownResolver) else success(RegistryResolver(ensName, it)) }
            .send()

        if (address.unwrapErrorOrNull()?.asTypeOrNull<Error.UnknownResolver>() != null) {
            return getOnchainResolverAddress(getParent(ensName))
        }

        return address
    }

    /**
     * If a call to [contract] reverts with [ExtendedResolver.OffchainLookup], complete it using
     * [ERC-3668: CCIP offchain data retrieval](https://eips.ethereum.org/EIPS/eip-3668). Returns what the call would
     * have returned.
     */
    private suspend fun resolveOffchain(
        revert: ExtendedResolver.OffchainLookup,
        contract: Address,
        lookupLimit: Int,
    ): Result<Bytes, Error> {
        // OffchainLookup.sender has to be the called contract
        if (revert.sender != contract) return failure(Error.NestedOffchainLookup)
        if (revert.callData.isEmpty) return failure(Error.CcipRevertDataInvalid("Calldata is empty!"))

        // get gateway result by trying urls one by one and passing sender and data returned by OffchainLookup error
        var gatewayError: Error? = null
        val gatewayResult = if (BatchGateway.LOCAL_URL in revert.urls) {
            val batch = executeBatch(revert.callData, MAX_NESTED_BATCHES).unwrapOrReturn { return failure(it.error) }
            gatewayError = batch.error
            batch.response
        } else {
            httpCall(revert.urls, revert.sender, revert.callData).unwrapOrReturn { return failure(it.error) }
        }

        // call contract.callbackFunction(gatewayResult, extraData). If this call is CCIP, repeat the procedure.
        val callbackData = AbiCodec.encodeWithPrefix(
            revert.callbackFunction,
            CALLBACK_FUNCTION_PARAM_TYPES,
            listOf(gatewayResult, revert.extraData),
        )

        val callbackResult = provider.call(
            CallRequest {
                to = contract
                data = Bytes(callbackData)
            },
            BlockId.LATEST,
        ).send()
        val error = callbackResult.unwrapErrorOrNull() ?: return success(callbackResult.unwrap())

        // If callback reverts with OffchainLookup error, resolve using recursive CCIP calls
        val lookup = error.revertDataOrNull()?.let { ExtendedResolver.OffchainLookup.decodeOrNull(it) }
        return when {
            lookup != null && lookupLimit <= 0 -> failure(Error.CcipLookupLimit)
            lookup != null -> resolveOffchain(lookup, contract, lookupLimit - 1)
            // the contract could not continue without the response of the gateway, so report why there is none
            else -> failure(gatewayError ?: Error.CcipCallbackFailed(error))
        }
    }

    /**
     * Response for a batch of CCIP-Read requests, with the [error] of the first one that failed.
     */
    private class BatchResponse(val response: Bytes, val error: Error?)

    private class GatewayFailure(val error: Error, val httpStatus: Int? = null)

    /**
     * Execute a batch of CCIP-Read requests, as per [ENSIP-21](https://docs.ens.domains/ensip/21). A failed request does
     * not fail the batch, because the contract that created it decides what to do. A request can be a batch too,
     * [depthLimit] is the number of batches that can be nested.
     */
    private suspend fun executeBatch(callData: Bytes, depthLimit: Int): Result<BatchResponse, GatewayFailure> {
        val requests = runCatching { BatchGateway.decodeQuery(callData) }.unwrapOrReturn {
            return failure(GatewayFailure(Error.CcipRevertDataInvalid("Batch gateway calldata is invalid: ${it.message}")))
        }

        var firstError: Error? = null
        val failures = ArrayList<Boolean>(requests.size)
        val responses = ArrayList<Bytes>(requests.size)
        for (request in requests) {
            val result = when {
                BatchGateway.LOCAL_URL !in request.urls -> httpCall(request.urls, request.sender, request.data)
                depthLimit <= 0 -> failure(GatewayFailure(Error.CcipLookupLimit))
                else -> executeBatch(request.data, depthLimit - 1).map { batch ->
                    if (firstError == null) firstError = batch.error
                    batch.response
                }
            }

            failures.add(result.isFailure())
            responses.add(
                result.unwrapOrElse { failure ->
                    if (firstError == null) firstError = failure.error
                    BatchGateway.encodeFailure(failure.httpStatus, failure.error.message ?: failure.error.toString())
                },
            )
        }

        return success(BatchResponse(BatchGateway.encodeResponse(failures, responses), firstError))
    }

    /**
     * Executes Cross-Chain Interoperability Protocol (CCIP-Read) request and returns opaque gateway response as [Bytes]
     * which is sent to the callbackFunction on Offchain Resolver contract.
     *
     * @param urls urls parameter of Offchain revert [ExtendedResolver.OffchainLookup]
     * @param sender sender parameter of [ExtendedResolver.OffchainLookup] - replacing {sender} RPC call parameter
     * @param calldata calldata parameter of [ExtendedResolver.OffchainLookup] - replacing {data} RPC call parameter
     */
    private suspend fun httpCall(
        urls: List<String>,
        sender: Address,
        calldata: Bytes,
    ): Result<Bytes, GatewayFailure> {
        if (urls.isEmpty()) return failure(
            GatewayFailure(Error.CcipCallFailed("No urls to resolve ens name!", null)),
        )

        var lastStatus: Int? = null
        for (url in urls) {
            if (!url.startsWith("https://") && !url.startsWith("http://")) continue

            var href = url.replace("{sender}", sender.toString())

            return try {
                val response = if (url.contains("{data}")) {
                    href = href.replace("{data}", calldata.toString())
                    httpClient.get(href)
                } else {
                    val requestDTO = EnsGatewayRequestDTO(calldata, sender.toString())
                    val body = Kotlinx.DEFAULT.encodeToString(
                        EnsGatewayRequestDTO.serializer(),
                        requestDTO,
                    )
                    httpClient.post(href) {
                        contentType(ContentType.Application.Json)
                        setBody(body)
                    }
                }
                lastStatus = response.status.value
                handleCcipResponse(response, href) ?: continue
            } catch (e: Exception) {
                LOG.err(e) { e.message ?: "" }
                failure(GatewayFailure(Error.CcipCallFailed("Unknown error", e)))
            }
        }

        return failure(
            GatewayFailure(
                Error.CcipCallFailed("All urls are invalid or got server response 5xx", null),
                lastStatus,
            ),
        )
    }

    /**
     * If CCIP [response] from [url]:
     * - is successful, decode it and return [Bytes].
     * - has status code 4xx, return error. Execution is stopped.
     * - has status code 5xx, return null and try another url, if present.
     */
    private suspend fun handleCcipResponse(
        response: HttpResponse,
        url: String,
    ): Result<Bytes, GatewayFailure>? {
        val code = response.status.value
        if (code in 200..299) {
            val text = response.bodyAsText()
            val gatewayRequestDTO =
                Kotlinx.DEFAULT.decodeFromString(EnsGatewayResponseDTO.serializer(), text)
            return success(gatewayRequestDTO.data)
        }

        return if (code in 400..499) {
            val msg =
                "Received status code: $code during CCIP call (url: $url, error: ${response.status.description})"
            LOG.err { msg }
            failure(GatewayFailure(Error.CcipCallFailed(msg, null), code))
        } else {
            LOG.wrn { "500 error during CCIP call: url: $url, error: ${response.status.description}" }
            null
        }
    }

    /**
     * Converts avatar URI to URL.
     *
     * If URI schema is:
     * - https or data, return unchanged
     * - ipfs, converts IPFS into HTTPS url
     * - eip155, resolves NFT avatar
     */
    private suspend fun matchAvatarUri(avatarUri: String, ensOwner: Address): Result<String, Error> {
        return when (val scheme = extractScheme(avatarUri)) {
            "https", "data" -> success(avatarUri)
            "ipfs" -> success(joinWithIPFSGateway(avatarUri))
            "eip155" -> {
                val nft = getAvatarNFT(avatarUri, ensOwner)
                if (nft.isFailure()) return failure(nft.unwrapError())

                resolveNftMetadata(nft.unwrap()).map {
                    when (extractScheme(it)) {
                        "ipfs" -> joinWithIPFSGateway(it)
                        else -> it
                    }
                }
            }

            else -> failure(Error.UnsupportedScheme(scheme ?: ""))
        }
    }

    /**
     * Retrieves [AvatarNFT] from [avatarUri] and returns it as [Result]. Performs NFT ownership validation.
     */
    private suspend fun getAvatarNFT(avatarUri: String, ensOwner: Address): Result<AvatarNFT, Error> {
        val parseResult = AvatarNFT.parse(avatarUri)
        if (parseResult.isFailure()) return parseResult
        val nftToken = parseResult.unwrap()

        // Validate that the NFT is on the same chain as the provider
        if (nftToken.chainId != provider.chainId) {
            return failure(Error.AvatarChainIdMismatch(nftToken.chainId, provider.chainId, avatarUri))
        }

        // validate NFT ownership
        when (nftToken.nftType) {
            AvatarNFTType.ERC721 -> {
                val nft = ERC721(provider, nftToken.nftAddr)
                val nftOwnerRes = nft.ownerOf(nftToken.tokenId).call(BlockId.LATEST).send()

                if (nftOwnerRes.isFailure()) {
                    return failure(
                        Error.AvatarParsing(
                            "Error when retrieving owner of nft ${nftToken.nftAddr} (token id: ${nftToken.tokenId})",
                            null,
                        ),
                    )
                }

                val nftOwner = nftOwnerRes.unwrap()
                if (nftOwner != ensOwner) {
                    return failure(
                        Error.IncorrectOwner(
                            "ENS name owner: $ensOwner does not match NFT owner: $nftOwner",
                        ),
                    )
                }
            }

            AvatarNFTType.ERC1155 -> {
                val nft = ERC1155(provider, nftToken.nftAddr)
                val balanceRes =
                    nft.balanceOf(ensOwner, nftToken.tokenId).call(BlockId.LATEST).send()

                if (balanceRes.isFailure()) {
                    return failure(
                        Error.AvatarParsing(
                            "Error when retrieving balance of nft ${nftToken.nftAddr} (token id: ${nftToken.tokenId}, owner: $ensOwner)",
                            null,
                        ),
                    )
                } else if (balanceRes.unwrap() == bigIntegerOf(0)) {
                    return failure(
                        Error.IncorrectOwner(
                            "ENS owner has 0 balance of token: ${nftToken.tokenId} for nft: ${nftToken.nftAddr}",
                        ),
                    )
                }
            }
        }

        return success(nftToken)
    }

    /**
     * Retrieves metadata URL from NFT, executes it and retrieves "image" parameter from result.
     *
     * Metadata URL [example](https://ipfs.io/ipfs/QmYTuHaoY1winNAxmf7JmCmSrkChuMAAnqgSuJBTiWZe9f):
     * ipfs://ipfs/QmYTuHaoY1winNAxmf7JmCmSrkChuMAAnqgSuJBTiWZe9f
     */
    private suspend fun resolveNftMetadata(token: AvatarNFT): Result<String, Error> {
        val metadataUriStr = when (token.nftType) {
            AvatarNFTType.ERC721 -> ERC721(provider, token.nftAddr)
                .tokenURI(token.tokenId)
                .call(BlockId.LATEST)
                .send()

            AvatarNFTType.ERC1155 -> ERC1155(provider, token.nftAddr)
                .uri(token.tokenId)
                .call(BlockId.LATEST)
                .send()
        }.unwrapOrReturn {
            return failure(
                Error.AvatarNftCallFailed(
                    "Error when retrieving metadata URL for token: ${token.tokenId} of NFT: ${token.nftAddr}",
                    it,
                ),
            )
        }

        if (token.nftType == AvatarNFTType.ERC1155) {
            // Replace {id} with token id, zero padded to 64 hex characters
            metadataUriStr.replace(
                "{id}",
                FastHex.encodeWithoutPrefix(AbiCodec.encode(AbiType.UInt(256), token.tokenId)),
            )
        }

        val metadataUri = if (extractScheme(metadataUriStr) == "ipfs") {
            joinWithIPFSGateway(metadataUriStr)
        } else {
            metadataUriStr
        }

        // Execute metadataUri request and extract "image" attribute
        return runCatching {
            val response = httpClient.get(metadataUri)
            if (!response.status.value.let { it in 200..299 }) {
                return failure(
                    Error.AvatarParsing(
                        "Error on executing NFT metadata URL: $metadataUri for token: ${token.tokenId} of NFT: ${token.nftAddr} (${response.status.description})",
                        null,
                    ),
                )
            }
            val text = response.bodyAsText()
            val metadataDTO = Kotlinx.DEFAULT.decodeFromString(MetadataDTO.serializer(), text)
            success(metadataDTO.image)
        }.unwrapOrReturn {
            return failure(
                Error.AvatarParsing(
                    "Error while execution metadata request for url: $metadataUri",
                    it,
                ),
            )
        }
    }

    /**
     * Get avatar URI text record from [ensName].
     */
    private suspend fun getAvatarUri(ensName: String): Result<String, Error> {
        return resolveTextInternal(ensName, "avatar").andThen { uriStr ->
            if (uriStr.isEmpty()) {
                failure(Error.FailedToResolve("Failed to resolve avatar of ens name: $ensName"))
            } else {
                success(uriStr)
            }
        }
    }

    /**
     * Get avatar URI text record from [address].
     */
    private suspend fun getAvatarUri(address: Address): Result<String, Error> {
        if (universalResolver == null) return getAvatarUriWithRegistry(address)

        val reverseAddr = reverseAddressEnsName(address)
        val nameHash = Bytes(NameHash.nameHash(reverseAddr))

        // Try to get avatar via text() for reverse address ENS. Most reverse resolvers only have a name, so an error is
        // expected.
        val textCall = ExtendedResolver.FUNCTION_TEXT.encodeCall(listOf(nameHash, "avatar"))
        val textRes = callUniversalResolver(universalResolver, NameHash.dnsEncode(reverseAddr), textCall)
            ?: return getAvatarUriWithRegistry(address)

        if (textRes.unwrapErrorOrNull() is UniversalResolver.ResolverNotFound) return failure(Error.UnknownResolver)

        val uri = textRes.unwrapOrNull()?.let { decodeRecord(AbiType.String, it.result).unwrapOrNull() }
        if (!uri.isNullOrEmpty()) return success(uri)

        // If text() is unsuccessful, reverse resolve address to ENS name, validate its ownership and forward resolve to avatar
        val ensName = resolveWithParameters(reverseAddr, ExtendedResolver.FUNCTION_NAME)
            .andThen { decodeRecord(AbiType.String, it) }
            .unwrapOrReturn { return failure(it) }

        if (ensName.isEmpty()) {
            return failure(Error.FailedToResolve("Failed to resolve ens name for address: $address"))
        }

        return getAvatarUriOfPrimaryName(ensName, address)
    }

    /**
     * Get avatar URI text record from [address], with the reverse resolver found in the ENSv1 registry.
     */
    private suspend fun getAvatarUriWithRegistry(address: Address): Result<String, Error> {
        // Build reverse address ENS
        val reverseAddr = reverseAddressEnsName(address)

        // Get resolver for reverse address ENS
        val resolverResponse = getOnchainResolver(reverseAddr)
        if (resolverResponse.isFailure()) return resolverResponse
        val reverseResolver = resolverResponse.unwrap()

        // Try to get avatar via text() for reverse address ENS
        val uriRes = reverseResolver.text(Bytes(NameHash.nameHash(reverseAddr)), "avatar")
            .call(BlockId.LATEST)
            .send()

        if (uriRes.isFailure() || uriRes.unwrap().isEmpty()) {
            val nameHash = runCatching { NameHash.nameHash(reverseAddr) }.unwrapOrReturn {
                return failure(Error.Normalisation(it))
            }

            // If text() is unsuccessful, reverse resolve address to ENS name, validate its ownership and forward resolve to avatar
            val nameRes = reverseResolver.name(Bytes(nameHash))
                .call(BlockId.LATEST)
                .send()
                .mapError<Error> {
                    Error.FailedToResolve(
                        "Failed to resolve ens name for address: $address",
                        it,
                    )
                }
            if (nameRes.isFailure()) return nameRes

            return getAvatarUriOfPrimaryName(nameRes.unwrap(), address)
        }

        return uriRes
    }

    /**
     * Get avatar URI text record from [ensName], the primary name of [address].
     */
    private suspend fun getAvatarUriOfPrimaryName(ensName: String, address: Address): Result<String, Error> {
        // Validate ENS name by "resolving the returned name and calling addr on the resolver, checking it matches the original Ethereum address"
        val resolvedRes = resolveAddressInternal(ensName)
        if (resolvedRes.isFailure()) return failure(resolvedRes.unwrapError())

        val resolved = resolvedRes.unwrap()
        if (resolved != address) {
            return failure(
                Error.IncorrectOwner("ENS name: $ensName resolves to: $resolved which is not equal to original address: $address"),
            )
        }

        // Forward resolve avatar
        return getAvatarUri(ensName)
    }

    /**
     * Build ENS name used for reverse address resolution: <address without prefix>.addr.reverse
     */
    private fun reverseAddressEnsName(address: Address): String {
        return "${address.toString().substring(2)}.$ENS_DOMAIN_REVERSE_REGISTER"
    }

    /**
     * Convert IPFS native URL into HTTPS using [IPFS_GATEWAY], as per
     * [specification](https://docs-ipfs-tech.ipns.dweb.link/how-to/address-ipfs-on-web/#ipfs-addressing-in-brief).
     */
    private fun joinWithIPFSGateway(uri: String): String {
        val path = uri.removePrefix("ipfs://").removePrefix("ipfs/")
        return IPFS_GATEWAY + path
    }

    private fun extractScheme(uri: String): String? = uri.substringBefore(":", "").ifEmpty { null }

    /**
     * Possible errors during ens name resolution
     */
    sealed class Error : ThrowableError {
        /**
         * Ens name is not valid.
         */
        data object EnsNameInvalid : Error()

        /**
         * Error on ens name normalisation attempt.
         */
        data class Normalisation(override val cause: Throwable) : Error() {
            override val message get() = "Failed to normalise ENS name"
        }

        // Errors when getting resolver address

        /**
         * Error on getting resolver address from the ENSv1 registry
         */
        data class ResolvingResolver(
            val registryAddress: Address,
            val nameHash: String,
        ) : Error() {
            override val message
                get() = "Error when getting resolver address from registry> $registryAddress for nameHash: $nameHash."
        }

        /**
         * No ENS resolver contract is registered for the name or any of its parents.
         */
        data object UnknownResolver : Error()

        // Errors when resolving ENS name with resolver

        /**
         * Resolver does not support selector
         */
        data class UnsupportedSelector(
            val resolver: Address,
            val selector: String,
        ) : Error() {
            override val message get() = "Resolver '$resolver' does not support selector '$selector'"
        }

        /**
         * Resolver address resolved ens name to an empty address.
         */
        data class UnknownEnsName(
            val resolverAddr: Address,
            val nameHash: String,
        ) : Error() {
            override val message get() = "Resolver '$resolverAddr' resolved namehash '$nameHash' to an empty address!"
        }

        /**
         * Resolver for ensName exists, but was not able to resolve it.
         */
        data class FailedToResolve(
            val reason: String,
            val error: ThrowableError? = null,
        ) : Error() {
            override val message get() = "Failed to resolve ens name: $reason"
            override val cause get() = error?.toException()
        }

        // Reverse lookup specific errors

        /**
         * Reverse lookup ENS name does not resolve to original address.
         * The owner of ENS name is incorrect
         */
        data class IncorrectOwner(override val message: String) : Error()

        /**
         * The ENS name resolved successfully, but the RPC call made against the resolved address failed.
         */
        data class RpcCallFailed(
            val method: String,
            val error: RpcError,
        ) : Error() {
            override val message get() = "RPC call '$method' failed after resolving the ENS name"
            override val cause get() = error.toException()
        }

        // Avatar specific errors

        /**
         * Avatar URI scheme is not supported
         */
        data class UnsupportedScheme(val scheme: String) : Error() {
            override val message get() = "Avatar URI scheme '$scheme' is not supported"
        }

        data class AvatarParsing(
            override val message: String,
            override val cause: Throwable?,
        ) : Error()

        /**
         * Retrieving the avatar NFT metadata URL from the token contract failed.
         */
        data class AvatarNftCallFailed(
            override val message: String,
            val error: ContractError,
        ) : Error() {
            override val cause get() = error.toException()
        }

        /**
         * Avatar NFT chain ID does not match the provider's chain ID.
         */
        data class AvatarChainIdMismatch(
            val avatarChainId: Long,
            val providerChainId: Long,
            val avatarUri: String,
        ) : Error() {
            override val message
                get() = "Avatar NFT chain ID $avatarChainId does not match provider chain ID $providerChainId (URI: $avatarUri)"
        }

        // CCIP specific errors

        /**
         * Cannot handle OffchainLookup raised inside nested call.
         */
        data object NestedOffchainLookup : Error()

        /**
         * CCIP calls reached a maximum limit.
         */
        data object CcipLookupLimit : Error()

        /**
         * Data returned with OffchainLookup error is invalid.
         */
        data class CcipRevertDataInvalid(override val message: String) : Error()

        /**
         * Unknown error during CCIP call execution.
         */
        data class CcipCallFailed(
            override val message: String,
            override val cause: Throwable?,
        ) : Error()

        /**
         * The RPC call to the CCIP callback function failed.
         */
        data class CcipCallbackFailed(val error: RpcError) : Error() {
            override val message get() = "CCIP callback call failed"
            override val cause get() = error.toException()
        }
    }

    companion object {
        private val ENSIP_10_INTERFACE_ID = Bytes("0x9061b923")
        private const val MAX_NESTED_BATCHES = 4
        private val CALLBACK_FUNCTION_PARAM_TYPES = listOf(AbiType.Bytes, AbiType.Bytes)
        private const val ENS_DOMAIN_REVERSE_REGISTER = "addr.reverse"
        private const val IPFS_GATEWAY = "https://ipfs.io/ipfs/"

        private val MAINNET_REGISTRY_ADDR = Address("0x00000000000C2E074eC69A0dFb2997BA6C7d2e1e")
        private val ROPSTEN_REGISTRY_ADDR = Address("0x00000000000C2E074eC69A0dFb2997BA6C7d2e1e")
        private val RINKEBY_REGISTRY_ADDR = Address("0x00000000000C2E074eC69A0dFb2997BA6C7d2e1e")
        private val GOERLI_REGISTRY_ADDR = Address("0x00000000000C2E074eC69A0dFb2997BA6C7d2e1e")
        private val SEPOLIA_REGISTRY_ADDR = Address("0x00000000000C2E074eC69A0dFb2997BA6C7d2e1e")

        private fun getRegistryAddress(chainId: Long): Address? {
            return when (chainId) {
                1L -> MAINNET_REGISTRY_ADDR
                3L -> ROPSTEN_REGISTRY_ADDR
                4L -> RINKEBY_REGISTRY_ADDR
                5L -> GOERLI_REGISTRY_ADDR
                11155111L -> SEPOLIA_REGISTRY_ADDR
                else -> null
            }
        }

        private val UNIVERSAL_RESOLVER_ADDR = Address("0xeEeEEEeE14D718C2B47D9923Deab1335E144EeEe")

        // https://docs.ens.domains/learn/deployments - a proxy, so the address stays the same when it is upgraded
        private fun getUniversalResolverAddress(chainId: Long): Address? {
            return when (chainId) {
                1L, 11155111L -> UNIVERSAL_RESOLVER_ADDR
                else -> null
            }
        }

        private fun getRegistryAddressOrThrow(chainId: Long): Address {
            return getRegistryAddress(chainId)
                ?: throw IllegalArgumentException("No registry address found for chain id: $chainId")
        }

        /**
         * Data a contract call reverted with.
         */
        private fun RpcError.revertDataOrNull(): Bytes? {
            val hex = (data as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
            return if (FastHex.isValidHex(hex)) Bytes(hex) else null
        }

        private fun getParent(name: String): String {
            val ensName = if (name.isNotEmpty()) name.trim() else ""

            return if (ensName == "." || !ensName.contains(".")) ""
            else ensName.substring(ensName.indexOf(".") + 1)
        }
    }
}

@Serializable
private data class EnsGatewayRequestDTO(
    val data: Bytes,
    val sender: String,
)

@Serializable
private data class EnsGatewayResponseDTO(val data: Bytes)
