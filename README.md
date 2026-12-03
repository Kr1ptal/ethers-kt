# <h1 align="center"> ethers-kt </h1>

<p style="text-align: center;"> <b>ethers-kt</b> is an async, high-performance Kotlin Multiplatform library for
interacting with EVM-based blockchains and Solana. It targets <b>JVM</b>, <b>Android</b>, <b>iOS</b> and <b>macOS</b>. </p>

## Features:

- **High Performance**: Optimized types and code to minimize the number of allocations and copying.

- **Clean Abstractions**: Intuitive, extensible, and easy to use.

- **Async**: RPC calls are coroutine-based — `send()` suspends rather than blocking. On JVM and Android you also get
  blocking (`sendAwait`) and `CompletableFuture` (`sendAsync`) variants as inherited members, so Java callers need no
  wrapping.

- **Safe**: RPC calls return an error object in case of failure, instead of throwing an exception.

- **Solana**: The separate [ethers-solana](ethers-solana/README.md) module provides Ed25519 signing, PDA derivation,
  legacy/v0 transactions, SOL/SPL/Token-2022 instructions, JSON-RPC, and six WebSocket subscription streams.

- **Smart contract bindings**:
    - Generate type-safe smart contract bindings from JSON-ABI files or from Foundry projects.
    - Complete support: events (anonymous), custom errors, structs, receive and fallback functions.
    - Custom errors can be resolved from any source (e.g. generated bindings, 4byte directory, etc...).
    - Payable and non-payable functions/constructors.
- **Signing**: transactions, messages ([EIP-191](https://eips.ethereum.org/EIPS/eip-191)) and typed data
  ([EIP-712](https://eips.ethereum.org/EIPS/eip-712)), with a raw private key, a BIP-39 mnemonic or a Google Cloud KMS
  key.
- **Batch RPC calls**:
    - **Batch JSON-RPC**: RPC calls can be batched together in a single request, reducing the number of round trips to
      the server.
    - **Multicall**: Aggregate multiple smart contract calls into a single call via `Multicall3` contract.

## Supported platforms

| Target                        | Notes            |
|-------------------------------|------------------|
| `jvm`                         | Java 11 bytecode |
| `android`                     | `minSdk 24`      |
| `iosArm64`                    | device           |
| `iosX64`, `iosSimulatorArm64` | simulator        |
| `macosArm64`                  |                  |

Everything except `ethers-abigen` and `ethers-signers-gcp` is available on every target. Those two are JVM-only by
nature — the first is build-time code generation, the second wraps the Google Cloud KMS client.

## 🚀 Quickstart

All releases are published to Maven Central. Changelog of each release can be found
under [Releases](https://github.com/Kr1ptal/ethers-kt/releases).

It's recommended to define BOM platform dependency to ensure that ethers-kt artifacts are compatible with each other.

```kotlin
plugins {
    id("io.kriptal.ethers.abigen-plugin") version "2.3.0"
}

// default values
ethersAbigen {
    directorySource("src/main/abi")
    outputDir = "generated/source/ethers/main/kotlin"
}

// Define a maven repository where the library is published
repositories {
    mavenCentral()

    // for snapshot versions, use the following repository
    //maven { url = uri("https://central.sonatype.com/repository/maven-snapshots/") }
}

dependencies {
    // Define a BOM and its version
    implementation(platform("io.kriptal.ethers:ethers-bom:2.3.0"))

    // Define any required artifacts without version
    implementation("io.kriptal.ethers:ethers-abi")
    implementation("io.kriptal.ethers:ethers-core")
    implementation("io.kriptal.ethers:ethers-providers")
    implementation("io.kriptal.ethers:ethers-signers")
}
```

In a multiplatform project, add the artifacts to `commonMain` instead:

```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(project.dependencies.platform("io.kriptal.ethers:ethers-bom:2.3.0"))

            implementation("io.kriptal.ethers:ethers-abi")
            implementation("io.kriptal.ethers:ethers-core")
            implementation("io.kriptal.ethers:ethers-providers")
            implementation("io.kriptal.ethers:ethers-signers")
        }
    }
}
```

To interact with the chain, you need to create a `Provider` instance, which is the main entry point for all RPC calls.

```kotlin
// create a provider, using a websocket as underlying transport
val provider = Provider.builder("<WS_URL>").buildAwait().unwrap()

// query the latest block number
val startBlockNum = provider.getBlockNumber().sendAwait().unwrap()
println("Starting at block $startBlockNum")

// subscribe to new blocks, blocking the calling thread. Use "forEachAsync" to stream without blocking the caller.
provider.subscribeNewHeads().sendAwait().unwrap().forEach {
    println("New Block: ${it.number}, ${it.number - startBlockNum} blocks since start")
}
```

`buildAwait` and `sendAwait` block the calling thread and exist only on JVM and Android. From common code — or any
coroutine — use the suspending `build()` and `send()` instead:

```kotlin
val provider = Provider.builder("<WS_URL>").build().unwrap()

val startBlockNum = provider.getBlockNumber().send().unwrap()
println("Starting at block $startBlockNum")

// "forEach" consumes on the calling thread on every platform. Its non-blocking counterpart, "forEachAsync",
// is JVM/Android-only - from common code, run this on a dispatcher of your choosing.
provider.subscribeNewHeads().send().unwrap().forEach {
    println("New Block: ${it.number}, ${it.number - startBlockNum} blocks since start")
}
```

## 🧭 Where to find things

Features are grouped by module, and some live in a module you might not check first - EIP-712 signing is in
`ethers-abi` rather than `ethers-signers`, for example. Use this index before concluding that something is not
supported.

| Feature | Module | Entry point | Docs / example |
|---|---|---|---|
| **Signing** | | | |
| Sign transactions (legacy, EIP-2930, EIP-1559, EIP-4844, EIP-7702) | `ethers-signers` | `Signer.signTransaction` (`io.ethers.signers`) | [README](ethers-signers/README.md) |
| Sign messages (EIP-191, `personal_sign`) | `ethers-signers` | `Signer.signMessage`, `Hashing.hashMessage` | [README](ethers-signers/README.md) |
| Sign typed data (EIP-712, `eth_signTypedData_v4`) | `ethers-abi` | `Signer.signTypedData`, `EIP712TypedData`, `EIP712Domain` (`io.ethers.abi.eip712`) | [README](ethers-abi/README.md#eip-712-typed-data), [generated struct][example-eip712-seaport], [hand-written struct][example-eip712-custom] |
| Recover the signer of a message or hash | `ethers-core` | `Signature.recoverFromMessage`, `Signature.recoverFromHash` (`io.ethers.core.types`) | [README](ethers-signers/README.md) |
| Private key and BIP-39 / BIP-32 mnemonic signers | `ethers-signers` | `PrivateKeySigner`, `MnemonicKeySource`; `MnemonicCode`, `HDPath` in `ethers-crypto` | [README](ethers-signers/README.md) |
| Google Cloud KMS signer (JVM-only) | `ethers-signers-gcp` | `GcpSigner` (`io.ethers.signers`) | KDoc of `GcpSigner` |
| secp256k1 keys, ECDSA sign / recover | `ethers-crypto` | `Secp256k1` (`io.ethers.crypto`) | [README](ethers-crypto/README.md) |
| **RPC** | | | |
| JSON-RPC over HTTP and WebSocket | `ethers-providers` | `Provider` (`io.ethers.providers`) | [README](ethers-providers/README.md) |
| Subscriptions and filter polling | `ethers-providers` | `Provider.subscribe*`, `Provider.watch*` | [README](ethers-providers/README.md#pubsub-functionality) |
| Batch JSON-RPC requests | `ethers-providers` | `batchRequest(...)`, `BatchRpcRequest` (`io.ethers.providers.types`) | [README](ethers-providers/README.md), [example][example-batch] |
| Call simulation: `eth_callMany`, state and block overrides, access lists | `ethers-providers` | `Provider.call`, `Provider.callMany`, `Provider.createAccessList`; `StateOverride`, `BlockOverride` in `ethers-core` | [example][example-simulate] |
| Tracing (`debug_trace*`) | `ethers-providers` | `Provider.traceCall`, `traceTransaction`, `traceBlock`; tracers in `io.ethers.core.types.tracers` | [example][example-simulate] |
| Custom RPC middleware | `ethers-providers` | `Middleware` (`io.ethers.providers.middleware`) | [README](ethers-providers/README.md) |
| Local Anvil node for tests (JVM-only) | `ethers-providers` | `AnvilProvider`, `AnvilBuilder` | KDoc of `AnvilProvider` |
| **Smart contracts** | | | |
| Generate type-safe contract bindings from JSON-ABI | `ethers-abigen-plugin` | `ethersAbigen { }` Gradle extension | [README](ethers-abigen-plugin/README.md), [example][example-erc20] |
| ABI encoding / decoding, packed encoding, function selectors | `ethers-abi` | `AbiCodec`, `AbiFunction`, `AbiType` (`io.ethers.abi`) | [README](ethers-abi/README.md), [example][example-decoding] |
| Hand-written structs, events and custom errors | `ethers-abi` | `ContractStruct`, `ContractEvent`, `CustomContractError` and their factories | [README](ethers-abi/README.md) |
| Query, watch and subscribe to contract events | `ethers-abi` | `EventFilter`, `<Event>.filter(provider)` | [README](ethers-abi/README.md), [example][example-events] |
| Decode reverts, panics and custom errors | `ethers-abi` | `ContractError`, `CustomErrorRegistry` (`io.ethers.abi.error`) | [README](ethers-abi/README.md) |
| Multicall | `ethers-abi` | `Multicall3` (`io.ethers.abi.call`) | [example][example-multicall] |
| ENS names, text records and avatars | `ethers-ens` | `EnsResolver`, `EnsMiddleware` (`io.ethers.ens`) | [README](ethers-ens/README.md) |
| **Types and utilities** | | | |
| Transaction types, decoding of raw transactions | `ethers-core` | `TxLegacy`, `TxAccessList`, `TxDynamicFee`, `TxBlob`, `TxSetCode`, `Authorization` (`io.ethers.core.types.transaction`) | [README](ethers-core/README.md) |
| Addresses: checksum, `CREATE` / `CREATE2` computation | `ethers-core` | `Address.toChecksumString`, `Address.computeCreate`, `Address.computeCreate2` | [README](ethers-core/README.md) |
| Unit conversion and gas price math | `ethers-core` | `EthUnit`, `GasUtils` (`io.ethers.core.utils`) | KDoc |
| Hashing: keccak256, sha256, HMAC-SHA512 | `ethers-common` | `Hashing` (`io.ethers.crypto`) | [README](ethers-crypto/README.md) |
| Hex, Base64 and Base58 codecs, `Result` type | `ethers-common` | `FastHex`, `FastBase64`, `Result` (`io.ethers.core`), `Base58` (`io.ethers.crypto`) | [README](ethers-core/README.md) |
| RLP encoding / decoding | `ethers-rlp` | `RlpEncoder`, `RlpDecoder` (`io.ethers.rlp`) | [README](ethers-rlp/README.md) |
| **Solana** | | | |
| Solana RPC, transactions, signing and built-in program instructions | `ethers-solana` | `SolanaProvider`, `KeypairSigner` (`io.ethers.solana`) | [README](ethers-solana/README.md) |
| Generate Solana program bindings from Anchor IDL | `ethers-abigen-plugin` | `ethersSolanaIdl { }` Gradle extension, backed by `ethers-solana-idl` | [README](ethers-abigen-plugin/README.md#solana-program-bindings) |

`ethers-common` and `ethers-rpc` are internal building blocks that the other modules expose transitively, so you never
depend on them directly. More runnable code is in the [examples](examples/src/jvmSharedMain/kotlin/io/ethers/examples)
module.

## 📦 Structure

Code is structured into multiple modules, each categorized by its purpose. Below is a brief overview of each module. For
a more in-depth explanation, please refer to the individual module's *README.md*.

- **[abi][abi-module]**: Provides ABI primitives with encoding/decoding logic for all types supported by the EVM,
  contract calls, events and custom errors, `Multicall3`, and **EIP-712** typed data hashing and signing
  (`io.ethers.abi.eip712`).

- **[abigen][abigen-module]**: Code for generating type-safe smart contract bindings from JSON-ABI files.

- **[abigen-plugin][abigen-plugin-module]**: Gradle plugin for generating smart contract bindings during the build
  process.

- **[core][core-module]**: Contains optimized base types.

- **[crypto][crypto-module]**: Includes cryptographic utilities for signing and verifying **ECDSA** signatures on the
  **secp256k1** curve.

- **[ens][ens-module]**: Full support for **ENS** names and avatars, with wildcard resolution and offchain resolution
  via CCIP-Read. `EnsResolver` resolves explicitly with typed errors, while `EnsMiddleware` is a
  `Middleware` layer that accepts an ENS name anywhere a call request is expected.

- **[providers][providers-module]**: Logic for interacting with **JSON-RPC API** using various transports (**HTTP**,
  **WebSocket**).

- **[rlp][rlp-module]**: Handles the encoding and decoding of RLP.

- **[signers][signers-module]**: Code for transaction/message signing, allowing multiple signing key sources:
  `hardware wallet`, `mnemonic` or `raw private key`. Signing of EIP-712 typed data is in the **abi** module.

- **[signers-gcp][signers-gcp-module]**: Signer backed by **Google Cloud KMS**. JVM-only.

- **[solana][solana-module]**: Solana support: Ed25519 signing, transactions, program instructions, JSON-RPC and
  WebSocket subscriptions.

- **solana-idl**: Code for generating type-safe Solana program bindings from IDL files. JVM-only, used through the
  **abigen-plugin**.

- **[logger][logger-module]**: Lightweight logging facade used across the other modules.

- **common**, **rpc**: Internal building blocks (hashing, hex codecs, `Result`; JSON-RPC client and batching), exposed
  transitively by the modules above.

## 🙋‍♂️ Contributing

We are happy to have you here! Opportunities to get involved with **ethers-kt** are open to everyone, no matter your
level of expertise. Please check the [CONTRIBUTING.md][contributing-md] to get started.

Before submitting a PR make sure to format the code and run all checks using the following command:

```shell
./gradlew ktlintFormat check
```

`check` builds and tests the Apple targets too, and Kotlin/Native cannot cross-compile those, so the command above only
completes on a **macOS** host. On Linux or Windows, run the JVM and Android half and let CI cover the rest:

```shell
./gradlew jvmKotest :ethers-abigen-plugin:test
```

Formatting is source-set scoped there as well — see the `java-test` job in [
`pull-request-checks.yml`][pr-checks-workflow] for the exact task list CI uses on Linux.

## Need help❓

First, check if any of the README files under each module answers your question. If the answer is not there please don't
open an issue. Instead, you can open a thread under [Discussions](https://github.com/Kr1ptal/ethers-kt/discussions).

## ❤️ Acknowledgements

This library has been made possible thanks to the inspiration provided by the following projects:

- [web3j](https://github.com/web3j/web3j)
- [ethers-rs](https://github.com/gakonst/ethers-rs)
- [reth](https://github.com/paradigmxyz/reth)
- [ethers-js](https://github.com/ethers-io/ethers.js/)

----------------------

<p style="text-align: center;"> <b>Proof of Work:</b> <a href="https://etherscan.io/tx/0x6b0f9ff6f53ec22d8d2d92b1beb193cdc523628951b5c81779fabce9f51db351">0x6b0f9ff6f53ec22d8d2d92b1beb193cdc523628951b5c81779fabce9f51db351</a> </p>

[contributing-md]: https://github.com/Kr1ptal/ethers-kt/blob/master/CONTRIBUTING.md

[pr-checks-workflow]: https://github.com/Kr1ptal/ethers-kt/blob/master/.github/workflows/pull-request-checks.yml

[abi-module]: https://github.com/Kr1ptal/ethers-kt/blob/master/ethers-abi/

[abigen-module]: https://github.com/Kr1ptal/ethers-kt/blob/master/ethers-abigen/

[abigen-plugin-module]: https://github.com/Kr1ptal/ethers-kt/blob/master/ethers-abigen-plugin/

[core-module]: https://github.com/Kr1ptal/ethers-kt/blob/master/ethers-core/

[crypto-module]: https://github.com/Kr1ptal/ethers-kt/blob/master/ethers-crypto/

[ens-module]: https://github.com/Kr1ptal/ethers-kt/blob/master/ethers-ens/

[providers-module]: https://github.com/Kr1ptal/ethers-kt/blob/master/ethers-providers/

[rlp-module]: https://github.com/Kr1ptal/ethers-kt/blob/master/ethers-rlp/

[signers-module]: https://github.com/Kr1ptal/ethers-kt/blob/master/ethers-signers/

[signers-gcp-module]: https://github.com/Kr1ptal/ethers-kt/blob/master/ethers-signers-gcp/

[logger-module]: https://github.com/Kr1ptal/ethers-kt/blob/master/logger/

[solana-module]: https://github.com/Kr1ptal/ethers-kt/blob/master/ethers-solana/

[example-eip712-seaport]: https://github.com/Kr1ptal/ethers-kt/blob/master/examples/src/jvmSharedMain/kotlin/io/ethers/examples/eip712/EIP712SeaportOrderSigning.kt

[example-eip712-custom]: https://github.com/Kr1ptal/ethers-kt/blob/master/examples/src/jvmSharedMain/kotlin/io/ethers/examples/eip712/EIP712CustomStructSigning.kt

[example-batch]: https://github.com/Kr1ptal/ethers-kt/blob/master/examples/src/jvmSharedMain/kotlin/io/ethers/examples/batchrequests/BatchRequests.kt

[example-simulate]: https://github.com/Kr1ptal/ethers-kt/blob/master/examples/src/jvmSharedMain/kotlin/io/ethers/examples/batchrequests/SimulateBlockTransactions.kt

[example-multicall]: https://github.com/Kr1ptal/ethers-kt/blob/master/examples/src/jvmSharedMain/kotlin/io/ethers/examples/batchrequests/Multicall.kt

[example-erc20]: https://github.com/Kr1ptal/ethers-kt/blob/master/examples/src/jvmSharedMain/kotlin/io/ethers/examples/abi/TransferERC20.kt

[example-decoding]: https://github.com/Kr1ptal/ethers-kt/blob/master/examples/src/jvmSharedMain/kotlin/io/ethers/examples/datadecoding/DataDecoding.kt

[example-events]: https://github.com/Kr1ptal/ethers-kt/blob/master/examples/src/jvmSharedMain/kotlin/io/ethers/examples/tokenswapwitheventlistening/TokenSwapWithEventListening.kt
