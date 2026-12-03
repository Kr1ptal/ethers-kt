# examples

Runnable examples of ethers-kt. Each file below has a `main` function; source files are under
[src/jvmSharedMain/kotlin/io/ethers/examples](src/jvmSharedMain/kotlin/io/ethers/examples). Contract bindings
(`io.ethers.examples.gen`) are generated at build time by the abigen Gradle plugin from the ABIs in
[src/main/abi](src/main/abi).

The examples compile against the **published release** of ethers-kt (`io.kriptal.ethers:*` and the abigen plugin at the
`ethers` version in [gradle/libs.versions.toml](../gradle/libs.versions.toml), see [build.gradle.kts](build.gradle.kts)),
not against the sources in this repository, so API added since that release is not available to them.

## Running an example

Pass the main class (file name plus `Kt`) with `-DmainClass`, and the example's command-line options with `--args`:

```bash
./gradlew :examples:jvmRun -DmainClass=io.ethers.examples.eip712.EIP712CustomStructSigningKt
./gradlew :examples:jvmRun -DmainClass=io.ethers.examples.batchrequests.MulticallKt --args="--rpcUrl <RPC URL>"
```

Every example except `EIP712CustomStructSigning` and `DataDecoding` connects to an Ethereum mainnet RPC node; the ones
that send transactions need a funded private key. Run an example with `--help` to list its options.

## Index

| Example | What it demonstrates | Modules and features used |
|---|---|---|
| [abi/TransferERC20.kt](src/jvmSharedMain/kotlin/io/ethers/examples/abi/TransferERC20.kt) | Send ERC20 tokens through a generated contract binding | abigen plugin bindings (`ERC20`), `Provider`, `PrivateKeySigner`, contract function `send(signer)` |
| [balancetracker/BalanceTracker.kt](src/jvmSharedMain/kotlin/io/ethers/examples/balancetracker/BalanceTracker.kt) | Track ETH and ERC20 balances of an address on every new block | `Provider.getBalance`, batching a list of requests with `sendAwait`, `subscribeNewHeads` with `watchNewBlockHashes` fallback, abigen bindings |
| [batchrequests/BatchRequests.kt](src/jvmSharedMain/kotlin/io/ethers/examples/batchrequests/BatchRequests.kt) | Read Uniswap and Sushiswap pool reserves in one batch to price WETH | JSON-RPC batching: `batchRequest` and manual `BatchRpcRequest`, abigen bindings (`UniswapV2Pair`) |
| [batchrequests/Multicall.kt](src/jvmSharedMain/kotlin/io/ethers/examples/batchrequests/Multicall.kt) | Aggregate ERC20 name / symbol / decimals calls into one call | ethers-abi `Multicall3.aggregate`, nested aggregations, `allowFailure`, `getAsAggregation` |
| [batchrequests/SimulateBlockTransactions.kt](src/jvmSharedMain/kotlin/io/ethers/examples/batchrequests/SimulateBlockTransactions.kt) | Re-simulate every transaction of each new block and compare with receipts | `Provider.traceCall`, `MuxTracer` / `CallTracer` / `PrestateTracer`, `StateOverride`, `toBlockOverride`, `subscribeNewHeads` |
| [datadecoding/DataDecoding.kt](src/jvmSharedMain/kotlin/io/ethers/examples/datadecoding/DataDecoding.kt) | Decode transaction calldata, with and without the contract ABI | `decodeCall` on generated function constants and on `AbiFunction` parsed from a signature (offline) |
| [eip712/EIP712CustomStructSigning.kt](src/jvmSharedMain/kotlin/io/ethers/examples/eip712/EIP712CustomStructSigning.kt) | Sign and verify EIP-712 typed data of a hand-written struct | ethers-abi `ContractStruct` / `StructFactory` / `AbiType.Struct` with a custom type name, `EIP712TypedData`, `EIP712Domain`, `Signer.signTypedData`, `EIP712Codec.encodeType`, typed data JSON via `Kotlinx.DEFAULT` (offline) |
| [eip712/EIP712SeaportOrderSigning.kt](src/jvmSharedMain/kotlin/io/ethers/examples/eip712/EIP712SeaportOrderSigning.kt) | Sign a Seaport order as EIP-712 typed data and validate it on-chain | abigen struct bindings (`Seaport_1_6`), `EIP712TypedData.from`, `EIP712TypedData.sign`, `EthUnit` |
| [functionselectors/FunctionSelectors.kt](src/jvmSharedMain/kotlin/io/ethers/examples/functionselectors/FunctionSelectors.kt) | Find recent transactions that call a given function selector | `AbiFunction` from a signature, generated function selectors, `Provider.getBlockWithTransactions` |
| [tokenswapwitheventlistening/TokenSwapWithEventListening.kt](src/jvmSharedMain/kotlin/io/ethers/examples/tokenswapwitheventlistening/TokenSwapWithEventListening.kt) | Swap ETH for a token on Uniswap V2 while listening for `Sync` events | event filters (`filter(provider).address`), `subscribe` with `watch` fallback, `forEachAsync`, payable call `value(...).send(signer)`, `awaitInclusion` |
| [UniswapV2FeeFinder.kt](src/jvmSharedMain/kotlin/io/ethers/examples/UniswapV2FeeFinder.kt) | Infer a Uniswap V2 pool's swap fee from recent swaps | historical log queries (`filter(provider).address(...).blockRange(...).query()`), calls at a past block, abigen bindings |
