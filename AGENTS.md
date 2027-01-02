# AGENTS.md

ethers-kt is an async Kotlin Multiplatform library (JVM, Android, iOS, macOS) for EVM chains and Solana, published to
Maven Central under `io.kriptal.ethers`. Features are grouped by module, and some sit in a module you would not check
first (EIP-712 signing is in ethers-abi, keccak-256 in ethers-common). Search this file, then the whole repository,
before concluding that something is not supported. Conventions: RPC calls return a `Result` instead of throwing;
`send()` and `build()` suspend; the blocking `sendAwait` / `buildAwait` and `CompletableFuture` `sendAsync` variants
exist only on JVM and Android.

## Module map

### ethers-providers

- Package `io.ethers.providers` (middleware in `io.ethers.providers.middleware`). Depend on it directly for EVM RPC.
  All targets; Anvil support is JVM-only.
- Connect: `Provider.builder(url)` (`http`/`https` or `ws`/`wss`), then `build()` / `build(chainId)` / `buildAwait()`.
- `Middleware` = `EthApi` + `DebugApi` + `NetApi` + `TxpoolApi` + `Web3Api`; custom layers delegate to `inner`.
- Reads: `getBlockNumber`, `getBalance`, `getCode`, `getStorage`, `getTransactionCount`, blocks, transactions,
  receipts (`getBlockReceipts`), `getLogs`, fees (`getFeeHistory`, `getBlobBaseFee`, `getMaxPriorityFeePerGas`).
- Calls and simulation: `call` with `StateOverride` / `BlockOverride`, `callMany` (`eth_callMany`, with `CallBundle`),
  `estimateGas`, `createAccessList`; tracing via `traceCall`, `traceCallMany`, `traceTransaction`, `traceBlock`.
- Sending: `fillTransaction`, `sendRawTransaction` returning `PendingTransaction` (`inclusion`, `awaitInclusion`).
- Streams: `watchLogs` / `watchNewBlockHashes` / ... return a `FilterPoller` (any transport); `subscribeLogs`,
  `subscribeNewHeads`, `subscribeNewPendingTransactions` return an `RpcSubscribe` (WebSocket only).
- Txpool, net, web3: `txpoolContent`, `txpoolStatus`, `txpoolInspect`, `getPeerCount`, `getClientVersion`.
- Testing (JVM): `AnvilBuilder` spawns a node, `AnvilProvider` adds cheat codes (`setBalance`, `mineNextBlock`, ...).
- Not here: transports, batching and `RpcError` are in ethers-rpc (same package); request/response types and tracers
  are in ethers-core; contract calls, event filters and `Multicall3` are in ethers-abi.
- Details: [README](ethers-providers/README.md)

### ethers-rpc

- Packages `io.ethers.providers`, `io.ethers.providers.types`. Transitive through ethers-providers and ethers-solana;
  depend on it directly only for JSON-RPC to a non-EVM service. All targets.
- Transports: `JsonRpcClient` interface, `HttpClient` (no subscriptions), `WsClient` (reconnects and resubscribes),
  configured with `RpcClientConfig`.
- Requests: `RpcRequest` (`send`, `sendAwait`, `sendAsync`; `map`, `andThen`, ...), `RpcCall`, `SuppliedRpcRequest`.
- Batching: `batchRequest(r1, ..., r12)`, `List<RpcRequest>.send()`, `BatchRpcRequest`.
- Subscriptions: `RpcSubscribe`, `SubscriptionDescriptor` (`SubscriptionDescriptor.ETHEREUM` by default).
- Errors: `RpcError` with `code`, `message`, `data` and checks such as `isMethodNotFound`, `isExecutionError`.
- Details: [README](ethers-rpc/README.md)

### ethers-core

- Package `io.ethers.core.types` (transactions in `.transaction`, tracers in `.tracers`; units in
  `io.ethers.core.utils`). Transitive through ethers-providers, ethers-abi and ethers-signers. All targets.
- Primitives: `Address` (`toChecksumString`, `computeCreate`, `computeCreate2(sender, salt, codeHash)`), `Hash`,
  `Bytes`, `Bloom`.
- Transactions: `TxLegacy`, `TxAccessList`, `TxDynamicFee`, `TxBlob` (`TxBlob.Sidecar`), `TxSetCode` (EIP-7702,
  `Authorization` with `recoverAuthority`, `null` if invalid); `TransactionUnsigned.signatureHash`,
  `TransactionSigned.rlpDecode`.
- Signatures: `Signature.recoverFromHash`, `recoverFromMessage`, `verifyFromHash`, `Signature.fromByteArray`.
- RPC types: `BlockWithTransactions`, `TransactionReceipt`, `Log`, `FeeHistory`, txpool types; `otherFields` keeps
  unknown (e.g. L2) fields. Requests: `CallRequest`, `BlockId`, `LogFilter`.
- Overrides: `StateOverride`, `AccountOverride`, `BlockOverride` (`Block.toBlockOverride`).
- Tracers: `CallTracer`, `PrestateTracer`, `FourByteTracer`, `StructTracer`, `MuxTracer`, `JSTracer`, `TracerConfig`.
- Units and gas: `EthUnit` (`toWei`, `fromWei`, ...), `GasUtils.getEffectiveGasTip` / `getEffectiveGasPrice`.
- Not here: `FastHex`, `Result`, `Hashing` are in ethers-common; signing is in ethers-signers; EIP-712 in ethers-abi.
- Details: [README](ethers-core/README.md)

### ethers-common

- Packages `io.ethers.core` and `io.ethers.crypto` (shared with ethers-core and ethers-crypto). Transitive through
  every other module; never needed as a direct dependency. All targets.
- `Result` (`Result.Success` / `Result.Failure`): `map`, `andThen`, `unwrap`, `unwrapOrNull`, `unwrapOrReturn`, ...;
  `ThrowableError` for error values.
- Codecs: `FastHex` (`encodeWithPrefix`, `decode`), `FastBase64`, `Base58`.
- Hashing: `Hashing.keccak256`, `Hashing.hashMessage` (EIP-191), `sha256`, `hmacSha512`, `sha256ripe160`,
  `blobVersionedHash` (EIP-4844), `generateRandomBytes`.
- JSON: `Kotlinx.DEFAULT`, `BigIntegerNumberSerializer`, `BigDecimalNumberSerializer`.
- Details: [README](ethers-common/README.md)

### ethers-abi

- Package `io.ethers.abi` (`.call`, `.error`, `.eip712`). Transitive through generated wrappers; depend on it directly
  to encode/decode without them. Brings ethers-core, ethers-providers and ethers-signers. All targets.
- Codec: `AbiCodec.encode` / `decode` / `encodePacked`, `AbiType.parseType`, `AbiFunction.parseSignature` (`selector`,
  `encodeCall`, `decodeCall`, `decodeResponse`), `AbiConstructor`.
- Hand-written types: `ContractStruct` + `StructFactory`, `AbiEvent`, `ContractEvent`, `EventFactory`.
- JSON: `AbiJson.encode` / `decode` for any `AbiType`; `StructJsonSerializer` for hand-written structs. Generated structs,
  events and errors are `@Serializable` with the abigen plugin's `kotlinxSerialization`; an event is its `Log` JSON plus the
  decoded arguments under `args`, an error is `errorName` + `args`; also for the sealed `<Contract>.Event` / `.Error`.
- Events: `Log.toEventOrNull`; `EventFactory.filter(provider)` returns an `EventFilter` with `query()`, `watch()`,
  `subscribe()`.
- Calls: `ReadFunctionCall`, `FunctionCall`, `PayableFunctionCall` (`call`, `send(signer)`, `traceCall`), deployment
  via `ConstructorCall` (`PendingContractDeploy`, simulated `CallDeploy`).
- Multicall: `Multicall3.aggregate`, `List<Aggregatable>.aggregate()`, `allowFailure`, `Multicall3.STATE_OVERRIDE`.
- Errors: `ContractError` (`RevertError`, `PanicError`, `CustomContractError`), `CustomErrorRegistry` with
  `prependResolver` / `appendResolver` for other sources (e.g. 4byte).
- EIP-712: `EIP712TypedData.from(struct, domain)`, `EIP712Domain`, `Signer.signTypedData`, `EIP712TypedData.sign`,
  `signatureHash()`, `EIP712Codec`; `EIP712TypedData` is `@Serializable` to and from `eth_signTypedData_v4` JSON.
  Structs for EIP-712 types in no contract ABI are generated by the abigen plugin from typed-data JSON.
  ERC-7739 smart account signatures: `Signer.signERC7739` / `ERC7739.sign`, `typedDataSign` (`TypedDataSign`
  wrapper), `wrapSignature`.
- Details: [README](ethers-abi/README.md)

### ethers-signers

- Package `io.ethers.signers`. Depend on it directly. Brings ethers-core and ethers-crypto. All targets.
- `Signer` interface (implement `signHash` to add a key source): `signTransaction` (EIP-155 for legacy),
  `signMessage` (EIP-191), `signHash`; non-throwing `trySignTransaction`, `trySignMessage`, `trySignHash`.
- Key sources: `PrivateKeySigner` (`PrivateKeySigner.random()`), `MnemonicKeySource` (`getAccount(index)`, `HDPath`).
- Not here: `Signer.signTypedData` (EIP-712) and `Signer.signERC7739` (smart account owner signatures) are in ethers-abi;
  signature recovery (`Signature.recoverFromHash`) is in ethers-core; `GcpSigner` is in ethers-signers-gcp;
  `MnemonicCode` and `HDPath` are in ethers-crypto.
- Details: [README](ethers-signers/README.md)

### ethers-signers-gcp

- Package `io.ethers.signers`. Depend on it directly; brings ethers-signers. JVM and Android only.
- `GcpSigner`: a `Signer` whose key stays in Google Cloud KMS (`EC_SIGN_SECP256K1_SHA256`); signs everything any
  `Signer` signs, including EIP-712 through ethers-abi.
- `GcpSigner.create(client, keyName)` fetches the address and returns a `Result` (`GcpSigner.AddressFetchError`); the
  constructors take a known `Address` and make no call.
- Details: [README](ethers-signers-gcp/README.md)

### ethers-crypto

- Packages `io.ethers.crypto`, `io.ethers.crypto.bip32`, `io.ethers.crypto.bip39`. Transitive through ethers-core and
  ethers-signers. All targets (native secp256k1 via JNI on JVM/Android).
- secp256k1: `Secp256k1.SigningKey` (`signHash`, `publicKey`), `Secp256k1.recoverPublicKey`,
  `Secp256k1.publicKeyToAddress`.
- BIP-32: `ExtendedSigningKey.fromSeed`, `derivePath`, `HDPath.parse`, `HDPath.ETHEREUM`.
- BIP-39: `MnemonicCode` (`fromRandomEntropy`, `getSeed`), `MnemonicWordListEnglish`.
- Not here: `Hashing` (keccak-256, EIP-191) and `Base58` are in ethers-common; account signing is in ethers-signers.
- Details: [README](ethers-crypto/README.md)

### ethers-rlp

- Package `io.ethers.rlp`. Transitive through ethers-core. All targets.
- `RlpEncoder` (`encode`, `encodeList`, `sizeOf`), `RlpDecoder` (`decodeLong`, `decodeULong`, `decodeByteArray`,
  `decodeListOrNull`, non-throwing variants), and `RlpEncodable` / `RlpDecodable` for custom types.
- Details: [README](ethers-rlp/README.md)

### ethers-ens

- Package `io.ethers.ens`. Depend on it directly; brings ethers-providers and ethers-abi. All targets.
- `EnsResolver`: `resolveAddress` (wildcard ENSIP-10, CCIP-Read ERC-3668), `resolveEnsName` (reverse), `resolveText`,
  `resolveAvatar` (ENSIP-12, NFT avatars), `getBalance` / `getCode` by name; typed `EnsResolver.Error`.
- `EnsMiddleware`: accepts `EnsCallRequest` in `call`, `estimateGas`, `createAccessList`,
  `fillTransaction`, `traceCall`, `callMany`, `traceCallMany`.
- `EnsNameCache` / `TtlEnsNameCache`, `EnsNormalize.normalize` (ENSIP-15), `NameHash.nameHash`, `NameHash.dnsEncode`.
- Mainnet and Sepolia resolve through the Universal Resolver (ENSv1 and ENSv2 names); other chains, or a custom
  `registryAddress`, through the ENSv1 registry, unless `universalResolverAddress` is passed. Registry address built in
  for Ethereum mainnet and testnets.
- Details: [README](ethers-ens/README.md)

### ethers-abigen-plugin

- Gradle plugin `io.kriptal.ethers.abigen-plugin` (apply it, do not depend on it). Works in KMP, JVM and Android
  projects; generated code needs ethers-abi (EVM) or ethers-solana (Solana) at runtime.
- `ethersAbigen { }`: `directorySource(path)` (default `src/main/abi`) or `foundrySource(...)` (runs `forge build`),
  `outputDir`, `functionRenames`, `generateMiddlewareExtensions`, `kotlinxSerialization` (JSON form of structs, events
  and errors), `abiReader`; `eip712DirectorySource(path)` (default
  `src/main/eip712`) generates structs from EIP-712 typed-data JSON (`PolymarketOrders.json` ->
  `PolymarketOrders.Order`), for types in no contract ABI.
- `ethersSolanaIdl { }`: Anchor IDL bindings, `directorySource` (default `src/main/idl`), `programAddress`,
  `seedByteOrder`, `kotlinxSerialization`, `strict`; the `ethersSolanaIdlReport` task lists what was not generated.
- Details: [README](ethers-abigen-plugin/README.md)

### ethers-abigen

- Package `io.ethers.abigen`. JVM build-time tool used by the plugin; depend on it only to generate programmatically.
- Readers: `JsonAbiReaderRegistry` (Foundry, Hardhat, Etherscan ABIs; add formats with `JsonAbiReader`).
- `AbiContractBuilder` writes one wrapper class (extends `AbiContract`) per contract: functions, `receive` /
  `fallback`, `deploy`, structs (usable as EIP-712 typed data), events with typed `Filter`s, custom errors registered
  in `CustomErrorFactoryResolver`, optional `Middleware.<contract>` extensions. Calls are `Multicall3.Aggregatable`.
- `EIP712TypesBuilder.fromJson(json, sourceName)` + `EIP712TypesBuilder(...).build()`: structs from EIP-712 typed-data
  JSON (a full document or a bare `types` object), nested in an object, through the same generator as ABI structs.
- `kotlinxSerialization = true` on either builder adds a nested `JsonSerializer` per struct, event and custom error.
- CLI: `io.ethers.abigen.AbigenCliKt` for builds that cannot apply the plugin (`--eip712-dir=<dir>` for EIP-712 types,
  `--kotlinx-serialization` for the JSON form).
- Details: [README](ethers-abigen/README.md)

### ethers-solana

- Packages under `io.ethers.solana` (`.types`, `.signers`, `.providers`, `.instruction`, `.program`,
  `.codec`, `.utils`). Depend on it directly; brings ethers-rpc and ethers-common, no EVM module. All targets (`NSData` overloads on Apple).
- Keys: `KeypairSigner` (Ed25519), `SolanaSigner`, `SolanaAddress` (`findProgramAddress`,
  `findAssociatedTokenAddress`, `createWithSeed`).
- Transactions: `SolanaTxLegacy`, `SolanaTxV0`, `SolanaTxV1`; `SolanaTransactionRequest` (`compile`, `durableNonce`,
  compute budget), multi-party signing via `SolanaTransactionSigned.Builder`, `AddressLookupTableAccount`.
- RPC: `SolanaProvider.builder(url)` implementing `SolanaApi` (`fillTransaction`, `simulateTransaction`,
  `sendTransaction` -> `PendingSolanaTransaction`, `getTransaction`); subscriptions `subscribeAccount`,
  `subscribeProgram`, `subscribeLogs`, `subscribeSignature`, `subscribeSlot` and more; batching from ethers-rpc.
- Programs: `SystemProgram`, `TokenProgram`, `Token2022Program`, `AssociatedTokenProgram`, `ComputeBudgetProgram`,
  `AddressLookupTableProgram`, `MemoProgram`, `Ed25519Program`, `Secp256k1Program`; custom `Instruction`.
- Program data runtime: `BorshReader` / `BorshWriter`, `SolanaAccountFactory`, `eventRecords`, `decodeEvents`,
  `SolanaProgramErrorDecoder`, `SolanaJson`. Units: `SolUnit`.
- Not here: generated program bindings come from ethers-solana-idl through the plugin's `ethersSolanaIdl`.
- Details: [README](ethers-solana/README.md)

### ethers-solana-idl

- Package `io.ethers.solana.idl`. JVM build-time tool used by the plugin's `ethersSolanaIdl`; generated bindings are
  multiplatform and need ethers-solana.
- `SolanaIdlReaderRegistry` (Anchor 0.1.x spec and legacy IDLs), `SolanaProgramBuilder` (`build()`, `writeTo`,
  `diagnostics`), options `seedByteOrders`, `kotlinxSerialization`, `strict`; CLI `io.ethers.solana.idl.SolanaIdlCliKt`.
- Details: [README](ethers-solana-idl/README.md)

### logger

- Package `io.ethers.logger`. Internal `implementation` dependency of ethers-providers, ethers-rpc and ethers-ens, not
  on your classpath; configure logging through your own kotlin-logging / SLF4J backend. All targets.
- Details: [README](logger/README.md)

### ethers-bom

- `io.kriptal.ethers:ethers-bom`, a `platform(...)` dependency that aligns the versions of all artifacts.
- Details: [README](ethers-bom/README.md)

### examples

- Runnable `main` functions (JVM): ERC-20 transfer, batching, `Multicall3`, block simulation with tracers, calldata
  decoding, EIP-712 signing (hand-written and generated structs), event listening, function selectors.
- Details: [README](examples/README.md)

## Known gaps

- No helper to sign an EIP-7702 `Authorization`; it must be built from an existing signature (ethers-core README).
- No hardware wallet signer: the key sources are `PrivateKeySigner`, `MnemonicKeySource` and `GcpSigner`; others are
  added by implementing `Signer`.
- No KZG computation: `TxBlob.Sidecar` takes blobs, commitments and proofs as given; only `blobVersionedHash` is
  computed.
- `HttpClient` does not support subscriptions; use `WsClient` or the `watch*` filter pollers.
- `sendAwait`, `buildAwait`, `sendAsync` and `AnvilProvider` do not exist on Apple targets; `ethers-signers-gcp` has
  no Apple artifacts.

## Contributing

Build, test, style and documentation rules are in [CLAUDE.md](CLAUDE.md); they apply to every agent, not only Claude
Code. When a user-facing feature changes, update the module's README Features list and its entry above.
