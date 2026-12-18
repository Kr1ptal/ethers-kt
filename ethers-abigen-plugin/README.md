# ethers-abigen-plugin

Gradle plugin (`io.kriptal.ethers.abigen-plugin`) that generates, during the build, type-safe Kotlin contract wrappers
from JSON-ABI files and structs from EIP-712 typed-data JSON (with `ethers-abigen`), and Kotlin bindings for Solana programs from IDL files (with
`ethers-solana-idl`). It works in Kotlin Multiplatform, JVM and Android projects. Apply it as a plugin, not as a
dependency; the generated code needs `ethers-abi` (EVM) or `ethers-solana` (Solana) at runtime.

## Features

- **EVM contract wrappers**: the `ethersAbigen` extension and task generate one wrapper per ABI file. What the
  wrappers contain (calls, deploy, events, filters, custom errors, structs) is listed in the
  [ethers-abigen README](../ethers-abigen/README.md).
- **ABI sources**: `directorySource(path)` (default `src/main/abi`; package from the directory structure, or
  `packageOverride`), and `foundrySource(destinationPackage)`, which runs `forge build` on a Foundry project
  (`foundryRoot`, default `src/main/solidity`; `foundryProfile`; `contractGlobFilters`) and reads its artifacts.
- **EIP-712 structs**: `eip712DirectorySource(path)` (default `src/main/eip712`; package from the directory structure,
  or `packageOverride`) generates Kotlin structs from EIP-712 typed-data JSON, for types that appear in no contract
  ABI. Each file becomes an object named after it, e.g. `PolymarketOrders.json` -> `PolymarketOrders.Order`. Details
  below.
- **Generation options**: `outputDir`, `functionRenames`, `generateMiddlewareExtensions` (call contracts as
  `provider.uniswapV2Pair.getReserves(pairAddress)`), and `abiReader` for other ABI file formats.
- **Solana program bindings**: the `ethersSolanaIdl` extension and task generate one program object per Anchor IDL
  (spec 0.1.x and legacy IDLs): `directorySource` (default `src/main/idl`, optional `packageOverride`),
  `programAddress`, `seedByteOrder`, `kotlinxSerialization`, `strict` and `idlReader`. The `ethersSolanaIdlReport`
  task logs declarations that could not be generated.
- **Generated Solana bindings**: accounts (fetch, watch, filters, field `select` / `combine` with `Fields`
  descriptors), PDA `find` functions, typed instruction builders and `resolve<Instruction>` account resolution
  (`SolanaAccountResolutionError`), events, errors, constants, `decodeInstruction` / `decodeAccount` / `decodeEvent` /
  `decodeError`, zero-copy layouts, monomorphized generic types, and an optional kotlinx.serialization JSON form.
  Details below.
- **Build integration**: generated sources are added to `commonMain` (Kotlin Multiplatform) or `main` (JVM, Android),
  Kotlin compile tasks depend on the generators, and both tasks are cacheable.

## Configuration

By default, the plugin reads the ABI files from `src/main/abi` and generates the wrappers
in `generated/source/ethers/main/kotlin`.

File directory structure for `directorySource` is used as package structure,
e.g. `src/main/abi/io/ethers/erc20/ERC20.json` will be generated as `io.ethers.erc20.ERC20`.

The generated code is registered as a source directory on the project's own Kotlin source set. In a Kotlin
Multiplatform project that is `commonMain`, so the wrappers are visible to every target; in a plain JVM or Android
project it is `main`. `directorySource` is a plain path and is unaffected either way - point it wherever you keep
the ABI files.

It supports the following configuration options:

```kotlin
plugins {
    id("io.kriptal.ethers.abigen-plugin") version "2.5.0"
}

ethersAbigen {
    // set by default
    directorySource("src/main/abi")

    // set by default
    outputDir = "generated/source/ethers/main/kotlin"

    // default is empty map
    functionRenames.putAll(
        mapOf(
            "approve" to "approveTokens",
            "transferFrom" to "transferTokensFrom",
        )
    )

    // generate a `Middleware.<contract>` extension per contract, e.g. `provider.uniswapV2Pair.getReserves(pairAddress)`
    // default is false
    generateMiddlewareExtensions = true

    // generate a kotlinx.serialization JSON form for structs, events and custom errors, and wire the
    // kotlinx.serialization compiler plugin into the Kotlin compilations (default: false)
    kotlinxSerialization = true

    // build a Foundry project with `forge build` and generate wrappers for its contracts into the given package
    foundrySource("com.example.contracts") {
        foundryRoot = "src/main/solidity" // set by default
    }

    // by default, it supports reading Foundry, Hardhat, and Etherscan artifacts
    abiReader { uri ->
        // read JsonAbi from uri
    }

    // set by default: EIP-712 typed-data JSON files, see below
    eip712DirectorySource("src/main/eip712")
}
```

### JSON form

With `kotlinxSerialization = true`, every struct (from an ABI or EIP-712 types), event and custom error also gets a
nested `JsonSerializer`, which its `@Serializable(with = ...)` annotation names. That one line is the whole setup: the
kotlinx.serialization runtime comes with `ethers-abi`, and the plugin adds the kotlinx.serialization compiler plugin to
the project's Kotlin compilations, at the project's own Kotlin version. A project that already applies
`org.jetbrains.kotlin.plugin.serialization` keeps it.

```kotlin
val json = Json.encodeToString(order) // {"salt":"1","maker":"0x...","metadata":"0x..."}
val decoded = Json.decodeFromString<PolymarketOrders.Order>(json)

// an event is its log with the decoded arguments under `args`
Json.encodeToString(transfer) // {"address":"0x...","topics":[...],...,"args":{"from":"0x...","to":"0x...","value":"1"}}

// a custom error is its name with the arguments, here encoded from any error of the contract
Json.encodeToString(Token.decodeErrorOrNull(revertData)) // {"errorName":"Rejected","args":{"reason":"..."}}
```

It works in lists, maps and your own `@Serializable` classes. The sealed `<Contract>.Event` and `<Contract>.Error`
supertypes have it as well, so the results of `decodeEventOrNull` and `decodeErrorOrNull` can be encoded, and decoded
back into the concrete type. The `<Function>Result` classes have no JSON form. See the
[ethers-abi README](../ethers-abi/README.md#json-form-of-abi-values) for the representation.

### EIP-712 structs

Many EIP-712 types never appear in a contract ABI: off-chain messages such as Polymarket's `ClobAuth`, ERC-7739
`TypedDataSign` wrappers, or a signed struct that is a prefix of the on-chain one. The `ethersAbigen` task also
generates Kotlin structs for those, from the same typed-data JSON that SDKs pass to `eth_signTypedData_v4`. It reads the
`*.json` files in `src/main/eip712`, each either a full typed-data document (`domain`, `message` and `primaryType` are
ignored) or a bare `types` object:

```json
{
  "Order": [
    { "name": "salt", "type": "uint256" },
    { "name": "maker", "type": "address" },
    { "name": "metadata", "type": "bytes32" }
  ],
  "TypedDataSign": [
    { "name": "contents", "type": "Order" },
    { "name": "salt", "type": "bytes32" }
  ]
}
```

Each file generates an object named after the file, with a struct class nested in it for every type except
`EIP712Domain`, which is `io.ethers.abi.eip712.EIP712Domain`. The directory structure is used as package structure, so
`src/main/eip712/com/example/PolymarketOrders.json` generates `com.example.PolymarketOrders.Order` and
`com.example.PolymarketOrders.TypedDataSign`. The structs are the same classes abigen generates for ABI structs, so
they work with `EIP712TypedData.from(struct, domain)`, `EIP712Codec` and `Signer.signTypedData`:

```kotlin
val order = PolymarketOrders.Order(salt = salt, maker = signer.address, metadata = metadata)
val signature = signer.signTypedData(EIP712TypedData.from(order, domain))
```

Type references (`Order`, `Order[]`, `Order[3]`) resolve within the file. An unknown or cyclic type, a non-canonical
one (`uint` instead of `uint256`) or malformed JSON fails the build, naming the file, struct and field. A file that
generates the same class as a contract wrapper or another file of the same package fails as well.

```kotlin
ethersAbigen {
    // set by default; eip712DirectorySource adds to it, and `eip712Sources.set(...)` replaces it
    eip712DirectorySource("src/main/eip712")

    // an additional source, generated into a fixed package regardless of the directory structure
    eip712DirectorySource("src/main/typed-data") {
        packageOverride = "com.example.signing"
    }
}
```

### Solana program bindings

The plugin also generates Kotlin bindings for Solana programs from IDL files, using the `ethers-solana-idl` module.
This is configured separately in the `ethersSolanaIdl` extension, and runs as the `ethersSolanaIdl` task. By default,
it reads the IDL files (`*.json`) from `src/main/idl` and generates the bindings in
`generated/source/ethers-solana/main/kotlin`. The generated code is added to the same source set as the contract
wrappers, and requires `ethers-solana` at runtime.

The directory structure is used as package structure, and each program is named after the program name its IDL
declares, e.g. `src/main/idl/com/example/whirlpool.json` will be generated as `com.example.Whirlpool`.

```kotlin
ethersSolanaIdl {
    // set by default; directorySource adds to it, and `sources.set(...)` replaces it
    directorySource("src/main/idl")

    // an additional source, generated into a fixed package regardless of the directory structure
    directorySource("src/main/idl-vendor") {
        packageOverride = "com.example.vendor"
    }

    // set by default
    outputDir = "generated/source/ethers-solana/main/kotlin"

    // use another deployment address than the one the IDL declares, e.g. on devnet or a local validator.
    // Keyed by the program name the IDL declares; naming a program no IDL declares fails the build.
    programAddress("whirlpool", "<base58 address>")

    // encode integer PDA seeds big-endian, for the whole program or one seed of one PDA account (default: little-endian)
    seedByteOrder("escrow", SeedByteOrder.BIG_ENDIAN)
    seedByteOrder("escrow", "vault", "nonce", SeedByteOrder.BIG_ENDIAN)

    // generate a kotlinx.serialization JSON form for structs, enums, events and instruction arguments, and wire the
    // kotlinx.serialization compiler plugin into the Kotlin compilations (default: false)
    kotlinxSerialization = true

    // by default, it supports reading Anchor IDLs: spec 0.1.x, and legacy IDLs from before Anchor 0.30
    idlReader { input ->
        // read IdlProgram from input
    }
}
```

Each program derived account of an instruction gets a `find` function on its accounts class, deriving the address
and bump from the account's seeds, e.g. `Escrow.OpenVaultAccounts.findVault(owner, nonce)`. IDLs do not record the
byte order a program encodes integer seeds in. Most programs use little-endian, the default, but some do not, and the
derived address is then wrong unless `seedByteOrder` is set for them.

With `kotlinxSerialization = true`, every struct, enum, event and instruction arguments class also gets a nested
`JsonSerializer`, which its `@Serializable(with = ...)` annotation names. The JSON form is separate from the binary
codecs, which stay as they are. That one line is the whole setup: the kotlinx.serialization runtime comes with
`ethers-solana`, and the plugin adds the kotlinx.serialization compiler plugin to the project's Kotlin compilations, at
the project's own Kotlin version, so `Json.encodeToString(pool)` and `Json.decodeFromString<Clmm.PoolState>(json)` find
the serializers, including in lists, maps and your own `@Serializable` classes. A project that already applies
`org.jetbrains.kotlin.plugin.serialization` keeps it, and the compiler plugin is not added twice. The option is off by
default because it adds a serializer object per type, which grows the generated code and matters most on Android. See the
[ethers-solana README](../ethers-solana/README.md#json-form-of-idl-values) for the representation.

To read only some fields, each account has a `Fields` object of the fields at a fixed offset with a fixed size, and
`select` reads those fields as one slice of the account data, which the node cuts before sending it:

```kotlin
val price = Clmm.PoolState.select { fields(sqrtPriceX64, tickCurrent) }
val pool = price.fetch(api, poolAddress).sendAwait().unwrap()
val tick = pool.tickCurrent
```

To return a typed value instead of a slice, use `combine` with one to five field descriptors and a constructor or
transformation. The transformation runs after all its fields decode successfully:

```kotlin
data class PoolPrice(val sqrtPriceX64: BigInteger, val tickCurrent: Int)

val price = Clmm.PoolState.select {
    combine(sqrtPriceX64, tickCurrent, ::PoolPrice)
}
val value: PoolPrice = price.fetch(api, poolAddress).sendAwait().unwrap()
```

`combine(...).map { ... }` can further transform the result. Fetch, batch fetch, watch, filter query and filter
subscription all preserve the selected result type. Field decode errors are returned as account decode errors;
exceptions from your transformation propagate. Use `fields(...)` when you need the raw slice and its metadata.

Each selected field reads as a property of the slice, which fails for a field the selection does not include. Java
calls `select` with the descriptors, `PoolState.Fields.tickCurrent`, and reads them with `slice.get(field)`.

A selection can also `watch` an account, and an account `filter` can `query` or `subscribe` with one. A slice has no
discriminator to check the account type by, unless it starts with the first field, so fetching by address checks the
owner only; filters select accounts by discriminator on the node.

Fields of fixed-size structs and elements of fixed-size arrays have descriptors too, reached as paths through their
field. Their offsets are the ones the codec reads them at, after the discriminator and including the padding a
zero-copy layout places before them. A descriptor of a struct or an array reads the whole value, and a slice that
selects it can also read the fields and elements within it:

```kotlin
val rewards = Clmm.PoolState.select {
    combine(rewardInfos[0].rewardState, rewardInfos[1].tokenMint) { state, mint -> state to mint }
}

val slice = Clmm.PoolState.select { fields(rewardInfos) }.fetch(api, poolAddress).sendAwait().unwrap()
val mint = slice[Clmm.PoolState.Fields.rewardInfos[2].tokenMint]
```

A struct field named like a member of a descriptor (`name`, `offset`, `size`, `read`, `write`) takes a `Field` suffix,
such as `slots[0].nameField`. An index outside the array throws `IndexOutOfBoundsException`, and descriptors with the
same path are equal, so selecting one twice selects it once.

A filter can compare any descriptor, nested or not, with `field(descriptor, value)`, which compares the bytes the
value encodes to at the descriptor's offset. A value with padding in its zero-copy layout is compared with zeros there.

```kotlin
val pools = Clmm.PoolState.filter(api).field(Clmm.PoolState.Fields.rewardInfos[0].tokenMint, mint).query()
```

Descriptors exist only where the offset and size are the same in every account. A field whose size varies, such as a
`Vec`, a `String`, an `Option` or an enum with data, has none, and nor does anything after it: those offsets depend on
the data of each account, so they are intentionally not guessed. Fields that take no bytes, such as an empty struct,
have nothing to select either. Each account's `Fields` documents which of its fields have no descriptor and why.

Not yet supported: the fields of a struct whose size varies have no descriptors, even those before its first
variable-size field, whose offsets are fixed.

Legacy IDLs, from before Anchor 0.30, are converted as Anchor converts them: names become snake_case and
discriminators are derived from them. They often declare no program address, which `programAddress` then provides, and
do not record zero-copy layouts, so their types are read as Borsh, which matches zero-copy accounts without padding.
Struct fields that a legacy IDL names alike, such as Rust's `_padding` and `padding`, are numbered from the first, and
the last keeps the name.

Zero-copy accounts (`#[account(zero_copy)]`, IDL `serialization` `bytemuck` or `bytemuckunsafe`) are decoded in the
layout the program sees on-chain, on Solana's SBF target. Only layouts the IDL fully describes are generated; the rest
are left out, or fail strict generation, with a diagnostic that says why (see below):

| IDL `repr`                                       | Generated | Layout                                                                                             |
|--------------------------------------------------|-----------|----------------------------------------------------------------------------------------------------|
| `{"kind": "c"}`, optionally with `align`         | yes       | Fields in order, each padded to its alignment; the size padded to the struct's alignment.          |
| `{"kind": "c", "packed": true}`                  | yes       | Fields back to back, no padding, aligned to 1.                                                     |
| `{"kind": "transparent"}`                        | yes       | Its one field of non-zero size or alignment above 1.                                               |
| absent or `{"kind": "rust", ...}`                | no        | Rust does not specify the field order of its default layout, even when packed.                     |
| `packed` and `align` together, invalid `align`   | no        | Rust rejects these layouts.                                                                        |

Primitive alignments follow the SBF data layout (`e-m:e-p:64:64-i64:64-n32:64-S128`): integers are aligned to their
size up to 8 bytes, and `u128`/`i128` to 8 bytes, unlike the 16 bytes of x86-64 since Rust 1.77. Public keys are
aligned to 1. 256-bit integers have no Rust primitive, so their alignment is unknown. They are generated only where no
padding can depend on it: in packed layouts, as the field of a transparent one, and in `bytemuck` C layouts. A
`bytemuck` IDL type stands for `derive(Pod)`, which only compiles without padding, so a `bytemuck` layout that would
need padding is rejected as not matching the program.

The Rust layout includes `#[zero_copy(unsafe)]` without a `#[repr]` of its own, which Anchor declares
`#[repr(packed)]`. Also rejected, by design, are:

- zero-copy enums and enum fields of zero-copy types. Anchor records `#[repr(u8)]`, `#[repr(u16)]` and others all as
  `{"kind": "rust"}`, and `#[repr(C, u8)]` as `{"kind": "c"}`, so the IDL never states the width of the discriminant. A
  plain `#[repr(C)]` discriminant takes at least 4 bytes on-chain.
- `custom` serialization, whose layout is defined by the program's own code.
- a zero-copy type with padding where Borsh encodes it, such as an instruction argument.

For a layout the IDL cannot describe, bind the type with a handwritten `SolanaCodec` instead.

Anchor records both `#[repr(packed)]` and `#[repr(packed(N))]` as `"packed": true`. The generator reads that as
`packed`, that is `packed(1)`, the form programs such as Raydium's CLMM use. A type declared
`#[repr(C, packed(N))]` with N above 1 and a field aligned above 1 is laid out differently from what the IDL implies,
and needs a handwritten codec.

#### Declarations that cannot be generated

Some declarations cannot be generated: a zero-copy layout the IDL cannot describe, `custom` serialization, an account
or event laid out as a generic type definition, a non-struct event, or a constant whose value is an expression rather
than a literal. An instantiation of a generic type definition is checked like any type, so one whose layout cannot be
generated, such as `Cell<String>` of a zero-copy `Cell<T>`, is left out by itself. By default such
a declaration is left out of the bindings, together with everything that depends on it:

- types containing it, directly or within options, vecs or arrays, and aliases to it;
- constants, accounts and events of those types;
- instructions with an argument or return value of those types, or a PDA seed read from the data of such an account.

What is generated still compiles and keeps the exact wire format: nothing is generated partially. Accounts, events and
instructions that are left out are also missing from `ACCOUNTS`, `EVENTS`, `INSTRUCTIONS` and the `decode*` functions,
which report their data as unrecognized.

Each declaration left out is logged as a warning, naming the IDL file and the program, with the reason and whether it
is intentionally unsupported (the IDL does not describe its wire format; bind it with a handwritten codec instead),
not supported yet, or invalid (a layout Rust rejects or that contradicts its serialization, or a value outside its
type). The `ethersSolanaIdlReport` task logs these warnings after every run of `ethersSolanaIdl`, including when its
output is up to date or comes from the build cache. The generated program object's documentation lists them too.

Lenient generation keeps the build going, but the bindings can have gaps that are only visible in these warnings.
Strict mode fails the build instead, listing every declaration that cannot be generated, in every IDL; it suits CI:

```kotlin
ethersSolanaIdl {
    strict = true // default: false
}
```

An invalid IDL, such as one referring to a type it does not declare, declarations whose Kotlin names collide, and
invalid configuration, such as a malformed address override or a seed byte order for a seed that does not exist, fail
the build in either mode.

`SolanaProgramBuilder` behaves the same: its `diagnostics` list what it leaves out, and `strict = true` makes it throw a
`SolanaIdlUnsupportedException` listing them. The `SolanaIdlCli` entry point prints them as warnings, or with
`--strict` processes every IDL and then exits with status 1, listing them for all of them.

#### Building instructions and resolving their accounts

Each instruction with accounts has up to three builders. All of them return the instruction's typed class, such as
`Escrow.Instruction.Withdraw`. This is the same class decoding returns:

```kotlin
// 1. every account, as the accounts class: no derivation, no RPC
val a = Escrow.withdraw(Escrow.WithdrawAccounts(user, pool, vault, authority, systemProgram), args)

// 2. every account as a parameter: null derives the account offline, without RPC
val b = Escrow.withdraw(user = me, authority = authority, args = args)

// 3. only where an account needs on-chain data: also resolves those accounts, over RPC
val c = Escrow.resolveWithdraw(api, user = me, args = args).sendAwait().unwrap()
```

The typed instruction extends `io.ethers.solana.instruction.Instruction`, so every transaction API takes it as it is.
On top of the inherited `programId`, `keys` and `data`, it holds:

- `accounts`: the accounts class, with every derived and resolved account in it;
- `args`;
- `remainingAccounts`.

```kotlin
val tx = SolanaTxV0.compile(me, blockhash, listOf(c, SystemProgram.transfer(me, to, 1_000L))).unwrap()
```

Its wire fields are encoded once when it is built, exactly as before, and are immutable. Equality is by wire content,
like any `Instruction`, so a typed instruction equals a plain one with the same program id, keys and data.

Decoding keeps the program id, keys and data it was given, so `Escrow.decodeInstruction(c).unwrap() == c`. A decoded
instruction can carry more privileges than its IDL requires, such as an extra writable flag. Rebuilding it from its
`accounts` gives the IDL's privileges, so the rebuilt instruction is not equal to the decoded one.

The second builder takes each account as a nullable parameter when the IDL lets it derive that account without
on-chain data, and derives the account when you pass null. It needs no `api` and nothing it does is asynchronous.
Accounts in a group are flattened into parameters named after their path, such as `escrowVault` for `escrow.vault`. It
derives:

- a fixed `address`;
- a PDA whose seeds, and `program` when that is set, are constants, instruction arguments, or other accounts' addresses.

The PDA is derived through the same `find` function, so seed encodings and byte orders are the same. Every other
account is a non-null parameter, so the compiler reports a missing account. This includes accounts in a PDA cycle and
PDAs that read an optional account. An account you pass is used as given. Passing a cached PDA saves its derivation,
which can take up to 255 hashes. Passing every account builds the same instruction, byte for byte, as the first
builder.

`resolve<Instruction>`, such as `resolveWithdraw`, is only generated when some account can only be derived from
on-chain data. Such an account either has `relations` (Anchor's `has_one`), or a PDA seed that reads a field of another
account's data. Its name says it makes RPC calls, like `fetch` and `watch`. It also takes those accounts as nullable
parameters, and resolves every null one before building. The resolved `accounts` are the accounts class the first
builder takes, so you can resolve them once and reuse them:

```kotlin
val built = Escrow.resolveWithdraw(api, user = me, args = args).sendAwait().unwrap()
send(built)
// later, no RPC
send(Escrow.withdraw(built.accounts, nextArgs))
```

Fixed addresses and PDAs never change, but accounts read from other accounts' data are only valid while that data
is unchanged on-chain. If an account has changed it, for example a new authority, resolve again.

`resolve<Instruction>` resolves each null account from the first of these that applies:

1. its fixed address;
2. its PDA seeds, including seeds that read a field of another account's data. A field seed is resolved only when its
   `account` names an account type this program declares;
3. its `relations`. Each related account's data is decoded as whichever of this program's account types its
   discriminator identifies. Only types with a pubkey field named after this account count. When there are several
   related accounts, they must all name the same address.

Optional accounts are never derived by any builder, and are absent when null. A way of deriving an account that depends
on an absent optional account is skipped. Each builder parameter documents how the account is derived, or why it is
not.

Accounts whose data a derivation reads are fetched with `getMultipleAccounts`. Each round fetches every account it
needs in one request, and no round reads older state than the round before it. Only accounts the program owns are
read. Resolution returns the first failure in instruction order as a typed `SolanaAccountResolutionError` and does
not throw:

| Error | Cause |
| --- | --- |
| `MissingAccount` | an account was left out, and every way to derive it depends on an optional account that was not given |
| `AccountNotFound` | an account whose data a derivation reads does not exist on chain |
| `OwnerMismatch` | that account is owned by another program |
| `AccountTypeMismatch` | its discriminator is not one of the account types the derivation reads |
| `Undecodable` | it has the right discriminator, but its data does not decode |
| `AmbiguousRelation` | related accounts name different addresses for the account |
| `InvalidSeeds` | the seeds cannot derive an address, such as a seed longer than 32 bytes |
| `DependencyCycle` | accounts can only be derived from each other; give one of them to break the cycle |
| `Rpc` | a fetch failed |

Nothing is inferred from names alone, and nothing is guessed. No builder derives an account from:

- a seed whose encoding the IDL does not determine. This is the same case where `find` takes the seed's bytes;
- a seed read from an account type this program does not declare;
- a `program` that is not a pubkey;
- a relation that no account type can follow.

Generation fails, naming the instruction, account or member, when:

- account parameters collide with each other;
- an account parameter collides with a builder's own parameter: `args`, `remainingAccounts` and `programId`, plus `api`
  and `commitment` for `resolve<Instruction>`;
- a `resolve<Instruction>` builder collides with another member, such as another instruction's builder.

Generic type definitions, with type and const parameters such as `struct RingBuffer<T, const N: usize>`, are
monomorphized: each distinct instantiation the program uses becomes a class of its own with a concrete codec, since a
const argument decides the layout, such as the length of `[T; N]`, and with it the offsets of the fields that follow.
An instantiation is named after its definition and arguments, a const argument after its parameter: `RingBuffer<u64, 3>`
becomes `RingBufferU64N3`, `Pair<u64, Option<Vec<String>>>` becomes `PairU64OptionVecString`, and `[u8; 4]` within an
argument becomes `Array4U8`. Arguments are compared as Rust compares types, so `Pair<Amount, u8>` with `type Amount = u64`
is `PairU64U8`, and generic aliases are inlined where they are used. A generic definition the program never uses is
not generated. Generation fails, in any mode, when an instantiation's name is already declared and when instantiation
would never end (as in `struct List<T> { next: Option<Box<List<Vec<T>>>> }`). An instantiation whose const argument
does not fit its parameter's type, or of a const parameter that is not an integer, is invalid, and an account or event
that is itself a generic definition is intentionally unsupported, as the IDL does not say which instantiation it holds;
these are left out with what depends on them, as described above.
Each generic struct with a generated instantiation also gets an interface named after the definition, which every
instantiation implements, so code can work with all of them at once:

```kotlin
interface Pair<out A, out B> { val first: A; val second: B }
data class PairU64U8(override val first: BigInteger, override val second: Int) : Pair<BigInteger, Int>
```

Its type parameters are the definition's type parameters, covariant, so a `PairU64U8` is also a `Pair<*, *>`. Kotlin
has no const generics, so const parameters are not part of it: `RingBufferU64N3` and `RingBufferU64N8` are both a
`RingBuffer<BigInteger>`. It declares each field whose Kotlin type the type parameters express: `T`, `Vec<T>` as
`List<T>`, `Option<Vec<T>>` as `List<T>?`, and a field of another generic struct as that struct's interface, such as
`Pair<T, Int>`. Fields whose Kotlin type differs between instantiations in another way are left out, and listed in the
interface's documentation: `Option<T>`, which is `SolanaOption<X>` when `T` is itself an option, `[T; N]`, which is
`SolanaBytes` when `T` is `u8`, and generic enums, which get no interface. The interface has no codec or JSON form;
each instantiation keeps its own.
A constant of a generic instantiation is generated as that instantiation's class, its value written as `Debug` writes
it, under the definition's own name: `Pair { first: 1, second: [1, 2] }` for a `Pair<u64, [u8; 2]>`. Field descriptors
reach into fixed-size instantiations like into any fixed-size struct, at the offsets the const arguments fix.

### Local testing of the plugin

To test the plugin locally, you must first build the shadow jar of the plugin. This can be done by running the following
Gradle command:

```shell
./gradlew :ethers-abigen-plugin:shadow
```

Then, in your project, you must apply the plugin using legacy `buildscript` syntax, and add the shadow jar as a
dependency:

```kts
buildscript {
    repositories {
        mavenLocal()
    }

    dependencies {
        classpath(files("/absolute/path/ethers-abigen-plugin/build/libs/ethers-abigen-plugin-2.5.1-SNAPSHOT.jar"))
    }
}

// apply the plugin by its id
apply(plugin = "io.kriptal.ethers.abigen-plugin")

configure<EthersAbigenExtension> {
    // configure the plugin here
}
```

## More

- Applied in this repository's [examples](../examples/build.gradle.kts), which generate wrappers from
  [examples/src/main/abi](../examples/src/main/abi).
- Tests: [EthersAbigenPluginTest.kt](src/test/kotlin/io/ethers/abigen/plugin/EthersAbigenPluginTest.kt),
  [EthersSolanaIdlPluginTest.kt](src/test/kotlin/io/ethers/abigen/plugin/EthersSolanaIdlPluginTest.kt),
  [EthersSolanaIdlSerializationTest.kt](src/test/kotlin/io/ethers/abigen/plugin/EthersSolanaIdlSerializationTest.kt).
- Related: [ethers-abigen](../ethers-abigen/README.md) (wrapper generator), [ethers-abi](../ethers-abi/README.md)
  (wrapper runtime), [ethers-solana-idl](../ethers-solana-idl/README.md) (IDL generator),
  [ethers-solana](../ethers-solana/README.md) (Solana runtime).
