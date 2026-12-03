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
- **Multicall3**: every generated function call is a `Multicall3.Aggregatable`, so it can be batched with
  `Multicall3.aggregate` (ethers-abi).
- **Command-line entry point**: `AbigenCli.kt` (`io.ethers.abigen.AbigenCliKt`, JVM),
  `<abi-directory> <output-directory> <package-name> [loader-prefix]`, for builds that cannot apply the Gradle plugin.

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
