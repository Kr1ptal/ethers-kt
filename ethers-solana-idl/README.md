# ethers-solana-idl

Reader of Solana program IDLs and generator of Kotlin bindings for them (package `io.ethers.solana.idl`). It is a JVM
build-time tool, used through the `ethersSolanaIdl` extension of the Gradle plugin in `ethers-abigen-plugin`; depend on
it directly only to run the generator programmatically. The generated bindings are multiplatform and need
`ethers-solana` at runtime.

## Features

- **IDL readers**: `SolanaIdlReaderRegistry.readIdlOrNull` / `tryReadIdl` (from `String`, `URL` or `InputStream`) read
  Anchor IDLs of spec 0.1.x (`AnchorIdlReader`, Anchor 0.30 and later) and legacy IDLs (`AnchorLegacyIdlReader`) into
  an `IdlProgram`, validated by `IdlValidator`. Other formats are added with a `SolanaIdlReader` and
  `SolanaIdlReaderRegistry.prependReader` / `appendReader` (package `io.ethers.solana.idl.reader`).
- **Bindings generation**: `SolanaProgramBuilder` (package `io.ethers.solana.idl.generator`) generates one program
  object per IDL with `build()` or `writeTo(directory)`: `PROGRAM_ID`, constants, types, accounts, events, errors and
  instructions with typed builders, PDA `find` functions and account resolution. What the bindings contain is described
  in the [ethers-abigen-plugin README](../ethers-abigen-plugin/README.md#solana-program-bindings).
- **Options**: `programName`, `seedByteOrders` (`SeedByteOrders`, `SeedByteOrder`; IDLs do not record the byte order
  of integer PDA seeds), `kotlinxSerialization` (JSON form of value types) and `strict`.
- **Diagnostics**: declarations that cannot be generated are left out with what depends on them and listed in
  `SolanaProgramBuilder.diagnostics` (`SolanaIdlDiagnostic`, with `Kind` and `Support`); with `strict = true` the
  builder throws `SolanaIdlUnsupportedException` instead.
- **Command-line entry point**: `SolanaIdlCli.kt` (`io.ethers.solana.idl.SolanaIdlCliKt`, JVM),
  `<idl-directory> <output-directory> <package-name>` with `--strict`, `--idl`, `--program-address`,
  `--seed-byte-order` and `--kotlinx-serialization`.

## 💻 Example

Generate bindings programmatically (the Gradle plugin's `ethersSolanaIdl` task does this for you):

```kotlin
val file = File("src/main/idl/whirlpool.json")
val program = SolanaIdlReaderRegistry.tryReadIdl(file.toURI().toURL()).unwrap()

val builder = SolanaProgramBuilder(
    program,
    "com.example",
    seedByteOrders = SeedByteOrders(SeedByteOrder.BIG_ENDIAN),
    kotlinxSerialization = true,
)
builder.diagnostics.forEach { println("not generated: $it") }

val canonicalName = builder.writeTo(File("build/generated/source/ethers-solana/main/kotlin"))
```

## More

- Gradle setup, configuration and the generated API:
  [ethers-abigen-plugin README](../ethers-abigen-plugin/README.md#solana-program-bindings).
- Runtime and JSON form of the generated values: [ethers-solana README](../ethers-solana/README.md).
- Headless generation: [SolanaIdlCli.kt](src/jvmMain/kotlin/io/ethers/solana/idl/SolanaIdlCli.kt).
- Tests: [generator/](src/jvmSharedTest/kotlin/io/ethers/solana/idl/generator),
  [reader/](src/jvmSharedTest/kotlin/io/ethers/solana/idl/reader), and the bindings generated from
  [src/commonTest/idl](src/commonTest/idl) and exercised on every target in `src/commonTest`.
