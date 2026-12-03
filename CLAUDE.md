# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

ethers-kt is an async, high-performance Kotlin Multiplatform library for interacting with EVM-based blockchains and Solana. It targets JVM, Android, iOS and macOS.

## Module Structure

- **ethers-abi**: ABI codec, contract calls, events, errors, Multicall3, EIP-712
- **ethers-abigen**: contract wrapper generator from JSON-ABI (JVM build-time tool)
- **ethers-abigen-plugin**: Gradle plugin running abigen and the Solana IDL generator
- **ethers-bom**: bill of materials (`java-platform`)
- **ethers-common**: `Result`, hex/Base64/Base58 codecs, hashing, JSON helpers
- **ethers-core**: EVM data types, transactions, signatures, overrides, tracers
- **ethers-crypto**: secp256k1, BIP-32, BIP-39
- **ethers-ens**: ENS resolution, text records, avatars
- **ethers-providers**: EVM `Provider` and `Middleware` (eth, debug, txpool, net, web3), Anvil
- **ethers-rlp**: RLP encoding and decoding
- **ethers-rpc**: chain-agnostic JSON-RPC transport, batching, subscriptions
- **ethers-signers**: `Signer`, private key and mnemonic signers
- **ethers-signers-gcp**: Google Cloud KMS signer (JVM and Android)
- **ethers-solana**: Solana keys, transactions, RPC, programs
- **ethers-solana-idl**: Solana program bindings generator from IDL (JVM build-time tool)
- **logger**: internal logging extensions
- **examples**: runnable examples, indexed in `examples/README.md`

[AGENTS.md](AGENTS.md) maps each module's features and entry points.

When adding or changing a user-facing feature, update the module's `README.md` Features list and its `AGENTS.md`
entry; update the root `README.md` only if the module's one-line summary changes. If the entry point lives in a
different module than the type it extends (like `Signer.signTypedData` in ethers-abi), mention it in the README of the
module where a reader would look.

## Kotlin Multiplatform Structure

The project uses Kotlin Multiplatform (KMP) with JVM, Android and Apple (`macosArm64`, `iosArm64`, `iosX64`, `iosSimulatorArm64`) targets. Code goes into `commonMain` unless it is bound to a platform.

### Source Set Hierarchy

```
commonMain            (most code lives here; must compile for every target)
├── jvmSharedMain     (shared JVM/Android code: blocking and CompletableFuture variants, JVM-bound libraries)
│   ├── jvmMain       (JVM-only, e.g. AnvilProvider, CLI entry points, secp256k1 JVM JNI)
│   └── androidMain   (Android-only, e.g. secp256k1 Android JNI)
└── nativeMain        (shared by the Apple targets: `actual` declarations that cannot live in jvmSharedMain)
```

Test source sets mirror it: `commonTest`, `jvmSharedTest` (also used by Android unit tests), `jvmTest`, `nativeTest`.

### Source Directory Layout

- `src/commonMain/kotlin` — multiplatform code (this is where most code goes)
- `src/commonTest/kotlin` — multiplatform tests (this is where most tests go)
- `src/jvmSharedMain/kotlin`, `src/jvmSharedTest/kotlin` — code and tests shared by JVM and Android, for APIs that cannot be common
- `src/jvmMain/kotlin`, `src/androidMain/kotlin` — single-platform code (rarely used)
- `src/nativeMain/kotlin`, `src/nativeTest/kotlin` — code and tests shared by the Apple targets
- `src/jmh/` — JMH benchmarks (JVM-only, in ethers-common, ethers-core, ethers-abi, ethers-rlp, ethers-rpc, ethers-providers, ethers-solana, ethers-solana-idl)

Apple targets can only be built on a macOS host. `commonMain` resolves `java.*` when only JVM-family targets are compiled, so on Linux compile a native klib (e.g. `:ethers-core:compileKotlinMacosArm64`) to check that common code is portable.

### Convention Plugins (buildSrc)

- `project-conventions` — applies KMP, KSP, Kotest, AGP, ktlint to all modules
- `kotlin-project-conventions` — configures JVM, Android and Apple targets, compiler options, intermediate source sets
- `maven-publish-conventions` — Maven Central publishing with Dokka javadoc
- `jmh-conventions` — JMH benchmark support via custom JVM compilation
- `static-data-generator` — generates Kotlin source from JSON/TXT data files
- `ktlint-conventions` — code formatting
- `signing-conventions` — GPG signing for publishing

### Special Modules

- **ethers-abigen-plugin** — standalone `kotlin("jvm")` module (not KMP) because `java-gradle-plugin` is incompatible with KMP. Has its own secp256k1 JVM version override and uses `useJUnitPlatform()` with `kotest-runner-junit5`.
- **ethers-bom** — `java-platform` module, not KMP.
- **ethers-crypto** — has per-platform dependencies: secp256k1 JNI for JVM vs Android, and a JDK vs OpenSSL cryptography provider for JVM/Android vs Apple.
- **ethers-signers-gcp** — JVM and Android only, with no `commonMain`: it wraps the Google Cloud KMS client, so it declares no Apple targets.
- **ethers-abigen**, **ethers-solana-idl** — JVM-only tools that nonetheless declare Apple targets, so that the bindings they generate into `commonTest` are compiled for every target. The ethers-abigen `generateContractWrappers` task runs `io.ethers.abigen.AbigenCli` (a JVM-only entry point in `src/jvmMain`) over the test ABIs and feeds the output into `commonTest`, so generated wrappers are compiled for every target. The Gradle plugin cannot be applied here because it belongs to this same build, hence the plain JVM process. The main compilations of both modules are empty and produce no klib, so `publish` must run with `-PethersPublishing`, which drops those targets.

## Common Commands

### Build and Check

```bash
# Build the entire project
./gradlew build

# Format code and run all checks
./gradlew ktlintFormat check

# Run all tests (kotest for KMP modules + JUnit for abigen-plugin)
./gradlew test

# Run only kotest tests (KMP modules)
./gradlew kotest

# Run tests for a specific module
./gradlew :ethers-core:kotest

# Run JMH benchmarks (optional class filter and extra JMH arguments)
./gradlew :ethers-solana:jmh -Pjmh.includes=SolanaTransactionCodecBenchmark -Pjmh.args="-prof gc"

# Analyze dependency sizes for a specific module
./gradlew :ethers-core:depsize
```

### Generate Smart Contract Bindings

```bash
# Add the abigen-plugin to your project's build.gradle.kts
plugins {
    id("io.kriptal.ethers.abigen-plugin") version "2.3.0"
}

# Configure the plugin
ethersAbigen {
    directorySource("src/main/abi")  # Directory with JSON-ABI files (the default)
    outputDir = "generated/source/ethers/main/kotlin"  # Output directory
}
```

## Code Architecture

### Provider System

The `Provider` class is the main entry point for all RPC calls to the blockchain. It:
- Makes asynchronous RPC requests with helper functions for awaiting results
- Returns error objects instead of throwing exceptions
- Supports both HTTP and WebSocket connections
- Allows batching of RPC calls

Example:
```kotlin
// Create a provider
val provider = Provider.builder("<URL>").buildAwait().unwrap()

// Query blockchain data
val blockNumber = provider.getBlockNumber().sendAwait().unwrap()
```

### Transaction and Type System

- The library provides optimized implementations of Ethereum types
- Transactions are represented with strong typing for different transaction types (Legacy, EIP-1559, etc.)
- Extensive support for ABI encoding/decoding with all EVM types
- RLP encoding/decoding for serialization

### Smart Contract Interaction

The library generates type-safe Kotlin bindings from contract ABIs:
- Full support for functions, events, custom errors, and structs
- Supports payable/non-payable functions
- Handles anonymous events
- Generated code includes builder patterns for method calls

### Signing System

Multiple options for transaction signing:
- Raw private keys
- Mnemonic seed phrases (BIP-39)
- Google Cloud KMS keys (`ethers-signers-gcp`)

## Testing Approach

The project uses Kotest 6 with the Kotest Gradle plugin for test discovery (no JUnit runner needed for KMP modules). Tests are organized by module:
- Unit tests are located in each module's `src/commonTest` directory, or `src/jvmSharedTest` when they need JVM-only APIs
- The Kotest Gradle plugin runs tests via the `kotest` task (the default `jvmTest` task is disabled)
- The `ethers-abigen-plugin` module is the exception: it uses `useJUnitPlatform()` with `kotest-runner-junit5` since it's a standalone JVM module
- Bug fixes must include a regression test that explicitly exercises the fixed behavior to prevent regressions
- New features must have tests covering the happy path, obvious failures, and edge cases
- Changes to abigen's generated output must stay multiplatform. The `AbigenCompiler`-based tests only compile the output for the JVM, so `java.math` types, `javaClass` and similar slip through; `:ethers-abigen:macosArm64Test`, which compiles the wrappers generated into `commonTest`, is what catches them
- Bump the generator's `OUTPUT_VERSION` (`AbiContractBuilder` for abigen, `SolanaProgramBuilder` for Solana IDL bindings) whenever generated output changes, so Gradle invalidates cached plugin results

## Releases

- The project version is `VERSION_NAME` in `gradle.properties`. `master` always carries a `-SNAPSHOT` version, also in the commit a release is tagged at: a release is built from its tag with `-PVERSION_NAME=<version>`.
- The `Release` workflow (`.github/workflows/release.yml`) opens a release pull request from a `release/vX.Y.Z` branch, and merging it publishes the release (`.github/workflows/publish-release.yml`). See the Releasing section of `CONTRIBUTING.md`.
- The pull request is prepared by `scripts/release-version.sh`, so a new file that mentions the released version must be added to that script. It currently updates `README.md`, `ethers-bom/README.md`, `ethers-abigen-plugin/README.md` and this file.
- The `ethers` version in `gradle/libs.versions.toml` is the *published* release that the `examples` module and the abigen plugin applied in `ethers-ens` resolve from Maven Central. The release script cannot bump it, since the new version is not published yet when the pull request is prepared; bump it by hand after a release and check that `:examples:compileKotlinJvm` still passes.
- Release notes are the `## [X.Y.Z]` section of `CHANGELOG.md`. The workflow generates it with git-cliff (`cliff.toml`) from the conventional commits since the last release, or uses a hand-written `## [Unreleased]` section if there is one. They are edited on the release branch.

## Code Style Guidelines

1. **Use regular imports, not fully qualified names**: Always use import statements at the top of the file rather than fully qualified class names inline. The only exception is when there's a naming conflict with another class that's already imported in the same file.

## Web Search Guidelines
1. **ALWAYS FETCH WEBSITES AS MARKDOWN**: Prepend all web requests with `https://markdown.new/<any-url-here>`, where `<any-url-here>` is the URL you want to fetch. This ensures that the content is returned in Markdown format, which is easier to parse and work with programmatically.
   - **Website exclusion** (these cannot be converted): `githubusercontent.com`

## Performance Guidelines

1. **Avoid unnecessary allocations and copies**: Return or reuse existing data structures directly instead of creating copies. If you already have the data in the right format, don't copy it.

2. **Prefer in-place operations**: Modify data structures in-place instead of creating temporary objects. For example, use `copyInto()` for shifting elements within a collection rather than creating intermediate collections.

3. **Use stdlib functions over manual implementations**: Standard library functions like `copyInto()`, `copyOf()`, `sortedBy()`, etc. are optimized and battle-tested. Avoid reimplementing them with manual loops.

## Contribution Guidelines

Before submitting code:
1. Format code with ktlint: `./gradlew ktlintFormat`
2. Run all checks: `./gradlew check`
3. Add tests for new functionality
4. Use conventional commits format for commit messages