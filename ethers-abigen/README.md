# ethers-abigen

Generator of type-safe Kotlin contract wrappers from JSON-ABI files (package `io.ethers.abigen`), built on the types of
`ethers-abi`. It is a JVM build-time tool, used through the Gradle plugin in `ethers-abigen-plugin`; depend on it
directly only to run the generator programmatically. The generated code itself is multiplatform and needs only
`ethers-abi` (and what it brings) at runtime.

## Features

- **ABI readers**: `JsonAbiReaderRegistry.readAbiOrNull` / `tryReadAbi` (from `String`, `URL` or `InputStream`) parse
  Foundry (`FoundryAbiReader`) and Hardhat (`HardhatAbiReader`) artifacts, which include bytecode, and Etherscan
  (`EtherscanAbiReader`) and single-item (`SingleElementAbiReader`) ABIs into a `JsonAbi`. Other formats are added
  by implementing `JsonAbiReader` and registering it with `JsonAbiReaderRegistry.prependReader` / `appendReader`.
- **Wrapper generation**: `AbiContractBuilder(contractName, packageName, destination, artifact, functionRenames,
  generateMiddlewareExtensions).build()` writes one Kotlin file per contract, a class extending `AbiContract`.
- **Functions**: one method per function, returning `ReadFunctionCall` (view/pure), `FunctionCall` or
  `PayableFunctionCall`, plus a static variant on the companion taking `provider` and `address`. Overloads get unique
  names, multiple return values become a nested `<Function>Result` data class, and each function has an
  `AbiFunction` constant `FUNCTION_<NAME>` for manual encoding/decoding. `functionRenames` renames functions.
- **Receive and fallback functions**: `receive()` and `fallback(data)` (payable or not).
- **Deployment**: when the ABI artifact has bytecode, a static `deploy(provider, ...)` returning `ConstructorCall` or
  `PayableConstructorCall`, and a `CONSTRUCTOR_ABI` constant.
- **Structs**: a data class per struct implementing `ContractStruct`, usable as EIP-712 typed data (see ethers-abi).
  A struct renamed in Kotlin because its name is reserved (`class` -> `classStruct`) keeps its Solidity name in
  `AbiType.Struct`, so its EIP-712 type hash is correct.
- **EIP-712 types**: `EIP712TypesBuilder.fromJson(json, sourceName)` parses EIP-712 typed-data JSON, either a full
  `eth_signTypedData_v4` document (`domain`, `message` and `primaryType` are ignored) or a bare `types` object, and
  `EIP712TypesBuilder(wrapperName, packageName, destination, types).build()` writes an `object` named `wrapperName`
  with a struct class nested in it for every type except `EIP712Domain` (that is `io.ethers.abi.eip712.EIP712Domain`).
  The structs come from the same generator as ABI structs, so they work with `EIP712TypedData.from`, `EIP712Codec`
  and `Signer.signTypedData`, and cover types that appear in no contract ABI: off-chain messages, ERC-7739
  `TypedDataSign` wrappers, or a signed struct that is a prefix of the on-chain one. Nested types (`Person`,
  `Person[]`, `Person[3]`) resolve within the file; unknown, non-canonical (`uint`) and cyclic types fail with the file,
  struct and field. Fields named after Kotlin keywords are escaped, and ones named `tuple` or `abiType` get a `_`
  prefix, keeping their EIP-712 name.
- **Events**: a class per event (anonymous and overloaded included) under a sealed `<Contract>.Event`, each an
  `EventFactory` with `filter(provider)`, `decodeOrNull` and `tryDecode`. Events with indexed parameters get a typed
  `Filter` with one method per indexed parameter, e.g. `Transfer.filter(provider).from(owner)`. The companion has
  `EVENTS`, `decodeEventOrNull` and `tryDecodeEvent` to decode a `Log` into any of the contract's events.
- **Custom errors**: a class per error under a sealed `<Contract>.Error` (a `CustomContractError`), with `ERRORS`,
  `decodeErrorOrNull` and `tryDecodeError`. Errors are registered in `CustomErrorFactoryResolver`, so reverts of any
  call decode into them; `ErrorLoaderBuilder` generates a loader class that registers every generated contract's
  errors on first use.
- **Middleware extensions** (opt-in, `generateMiddlewareExtensions = true`): a `<Contract>Scope` value class and a
  `Middleware.<contract>` extension property, so functions are called as
  `provider.uniswapV2Pair.getReserves(pairAddress)` without creating a wrapper instance.
- **JSON form** (opt-in, `kotlinxSerialization = true` on both builders): a nested kotlinx.serialization
  `JsonSerializer` per struct, event and custom error, and for the sealed `<Contract>.Event` and `<Contract>.Error`,
  named by the type's `@Serializable` annotation. See the
  [ethers-abi README](../ethers-abi/README.md#json-form-of-abi-values) for the representation.
- **Multicall3**: every generated function call is a `Multicall3.Aggregatable`, so it can be batched with
  `Multicall3.aggregate` (ethers-abi).
- **Command-line entry point**: `AbigenCli.kt` (`io.ethers.abigen.AbigenCliKt`, JVM),
  `<abi-directory> <output-directory> <package-name> [loader-prefix] [--eip712-dir=<dir>]
  [--kotlinx-serialization]`, for builds that cannot apply the Gradle plugin.

## 💻 Example

Generate a wrapper programmatically (the Gradle plugin does this for you):

```kotlin
val file = File("src/main/abi/TestContract.json")
val abi = JsonAbiReaderRegistry.readAbiOrNull(file.toURI().toURL()) ?: throw Exception("Failed to read ABI")

val canonicalName = AbiContractBuilder(
    contractName = file.nameWithoutExtension,
    packageName = "io.ethers.abigen.test",
    destination = File("build/generated/source/ethers/main/kotlin"),
    artifact = abi,
    functionRenames = emptyMap(),
).build()
```

Generate structs from EIP-712 types, e.g. the `types` that an SDK passes to `eth_signTypedData_v4`:

```kotlin
val file = File("src/main/eip712/PolymarketOrders.json")
val types = EIP712TypesBuilder.fromJson(file.readText(), file.path)

// generates `io.ethers.abigen.test.PolymarketOrders`, with a nested class per type, e.g. `PolymarketOrders.Order`
EIP712TypesBuilder(file.nameWithoutExtension, "io.ethers.abigen.test", File("build/generated/source/ethers/main/kotlin"), types)
    .build()
```

## More

- Gradle setup and configuration: [ethers-abigen-plugin README](../ethers-abigen-plugin/README.md).
- Generated code in use: [Multicall.kt](../examples/src/jvmSharedMain/kotlin/io/ethers/examples/batchrequests/Multicall.kt),
  [TransferERC20.kt](../examples/src/jvmSharedMain/kotlin/io/ethers/examples/abi/TransferERC20.kt),
  [UniswapV2FeeFinder.kt](../examples/src/jvmSharedMain/kotlin/io/ethers/examples/UniswapV2FeeFinder.kt),
  [EIP712SeaportOrderSigning.kt](../examples/src/jvmSharedMain/kotlin/io/ethers/examples/eip712/EIP712SeaportOrderSigning.kt).
- Headless generation: [AbigenCli.kt](src/jvmMain/kotlin/io/ethers/abigen/AbigenCli.kt).
- Tests: [cases/](src/jvmSharedTest/kotlin/io/ethers/abigen/cases) over the ABIs in
  [resources/abi](src/jvmSharedTest/resources/abi).
- Related: [ethers-abi](../ethers-abi/README.md) (runtime types of the generated code).
