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
  legacy/v0/v1 transactions, System/SPL/Token-2022 instructions, JSON-RPC, and WebSocket subscriptions.

- **Smart contract bindings**:
    - Generate type-safe smart contract bindings from JSON-ABI files or from Foundry projects.
    - Complete support: events (anonymous), custom errors, structs, receive and fallback functions.
    - Custom errors can be resolved from any source (e.g. generated bindings, 4byte directory, etc...).
    - Payable and non-payable functions/constructors.

- **Signing**: transactions, EIP-191 messages and EIP-712 typed data, with a private key, mnemonic or Cloud KMS key.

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

Every library module is available on every target, with these exceptions: `ethers-signers-gcp` targets JVM and
Android only, as it wraps the Google Cloud KMS Java client; `ethers-abigen` and `ethers-solana-idl` are build-time
generators that run on the JVM, usually through the Gradle plugin, and the code they generate is multiplatform.

## 🚀 Quickstart

All releases are published to Maven Central. Changelog of each release can be found
under [Releases](https://github.com/Kr1ptal/ethers-kt/releases).

It's recommended to define BOM platform dependency to ensure that ethers-kt artifacts are compatible with each other.

```kotlin
plugins {
    id("io.kriptal.ethers.abigen-plugin") version "2.4.0"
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
    implementation(platform("io.kriptal.ethers:ethers-bom:2.4.0"))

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
            implementation(project.dependencies.platform("io.kriptal.ethers:ethers-bom:2.4.0"))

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

## 📦 Modules

Each module's README lists its complete feature set. Some features live in a module you might not check first; the
entries below point to them.

**EVM**

- [ethers-providers](ethers-providers/README.md): `Provider` and `Middleware` for the eth, debug, txpool, net and web3
  RPC namespaces: calls with state overrides, `eth_callMany`, tracing, filter polling, subscriptions, Anvil (JVM-only).
- [ethers-core](ethers-core/README.md): EVM types: addresses (checksums, `CREATE`/`CREATE2`), all transaction types
  including EIP-4844 and EIP-7702, signatures and signer recovery, overrides, tracers, unit and gas conversion.
- [ethers-abi](ethers-abi/README.md): ABI encoding and decoding, contract calls and deployments, event filters, revert
  and custom error decoding, `Multicall3`, and EIP-712 typed data hashing and signing.
- [ethers-signers](ethers-signers/README.md): the `Signer` interface; signs transactions, EIP-191 messages and hashes
  with a private key or BIP-39 mnemonic. EIP-712 typed data: see ethers-abi. Signature recovery: see ethers-core.
- [ethers-signers-gcp](ethers-signers-gcp/README.md): a `Signer` backed by a Google Cloud KMS key. JVM and Android only.
- [ethers-crypto](ethers-crypto/README.md): secp256k1 signing and key recovery, BIP-32 HD keys, BIP-39 mnemonics.
  Keccak-256, SHA-256 and EIP-191 message hashing are in ethers-common.
- [ethers-rlp](ethers-rlp/README.md): RLP encoding and decoding.
- [ethers-ens](ethers-ens/README.md): ENS forward and reverse resolution, text records, avatars, wildcard and
  CCIP-Read resolution, and a middleware that accepts ENS names in call requests.

**Solana**

- [ethers-solana](ethers-solana/README.md): Ed25519 signing, PDAs, legacy/v0/v1 transactions, JSON-RPC and WebSocket
  subscriptions, System/SPL Token/Token-2022 instructions, and the runtime used by generated program bindings.

**Code generation**

- [ethers-abigen-plugin](ethers-abigen-plugin/README.md): Gradle plugin generating contract wrappers from JSON-ABI files
  or a Foundry project, structs from EIP-712 typed-data JSON, and Solana program bindings from Anchor IDL files.
- [ethers-abigen](ethers-abigen/README.md): the contract wrapper and EIP-712 struct generator behind the plugin, also
  usable from the command line. JVM build-time tool.
- [ethers-solana-idl](ethers-solana-idl/README.md): the Solana IDL reader and bindings generator behind the plugin.
  JVM build-time tool.

**Internal building blocks** (transitive: you do not depend on them directly)

- [ethers-common](ethers-common/README.md): `Result`, hex/Base64/Base58 codecs, hashing (keccak-256, EIP-191, SHA-256,
  HMAC-SHA512) and JSON helpers, in packages `io.ethers.core` and `io.ethers.crypto`.
- [ethers-rpc](ethers-rpc/README.md): chain-agnostic JSON-RPC client over HTTP and WebSocket, request batching and
  subscriptions, in package `io.ethers.providers`.
- [logger](logger/README.md): logging extensions over kotlin-logging used inside the library.

[ethers-bom](ethers-bom/README.md) aligns the versions of all artifacts (see Quickstart). Runnable examples are indexed
in [examples/README.md](examples/README.md).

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

