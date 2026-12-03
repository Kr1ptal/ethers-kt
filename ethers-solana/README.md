# ethers-solana

Solana support for ethers-kt on JVM (Java 11+), Android, iOS, and macOS: keys and signing, transactions of every
version, the full JSON-RPC and WebSocket API, built-in program instructions, and the runtime that IDL-generated
program bindings use. Depend on `io.kriptal.ethers:ethers-solana` directly (published since 2.2.0, versioned by the
ethers BOM); within this repository use `implementation(project(":ethers-solana"))`. Packages live under
`io.ethers.solana`.

The module builds on `ethers-rpc` and `ethers-common`, the chain-agnostic layers, and reuses their HTTP/WebSocket
clients, request batching, errors, and coroutine/blocking/future execution APIs. It pulls in no EVM module, so
nothing Ethereum-specific is transitive.

## Features

### Keys, addresses and signing

- **Keys and signing**: Ed25519 key pairs with `KeypairSigner` (`random`, `fromSeed`, `fromSecretKey`), the
  `SolanaSigner` interface for other key sources, and `SolanaAddress.verify` for detached signatures.
- **Addresses and derivation**: `SolanaAddress`, `SolanaSignature`, `SolanaBlockhash` (base58, fixed length); PDAs
  with `SolanaAddress.findProgramAddress` / `createProgramAddress` (returns `ProgramDerivedAddress` with its bump),
  `findAssociatedTokenAddress`, `createWithSeed`, and `isOnCurve`. Well-known program IDs are in `Programs`.
- **Binary values**: immutable `SolanaBytes` with explicit base58, base64 and hex encodings. See
  [Binary values](#binary-values).

### Transactions

- **Every transaction version**: `SolanaTxLegacy`, `SolanaTxV0` (address lookup tables) and `SolanaTxV1`
  (SIMD-0385, 4096-byte envelopes, inline `SolanaTransactionConfig`), behind `SolanaTransactionUnsigned` and the
  read-only `SolanaTransaction` interface. See [Transaction types and signing](#transaction-types-and-signing) and
  [V1 transactions](#v1-transactions).
- **Transaction requests**: the immutable `SolanaTransactionRequest` builder (fee payer, blockhash, instructions,
  compute-unit limit/price, priority fee, heap size, `durableNonce`). `compile` picks legacy or v0, whichever is
  smaller, and selects lookup tables automatically; `compileLegacy`, `compileV0` and `compileV1` choose explicitly.
  See [Durable-nonce requests](#durable-nonce-requests).
- **Multi-party signing**: `sign`, `signingBuilder`, `SolanaTransactionSigned.Builder` (`addSignature`,
  `missingSigners`, `serializePartial` / `deserializePartial`) for collecting signatures offline.
- **Encoding and decoding**: `serializeMessage`, `serialize`, `serializeForSimulation`, `toBase64`, and their
  `deserialize`/`fromBase64` counterparts; every decoder returns `Result<_, SolanaTransactionError>`.
- **Inspection and rebuilding**: compute budget of any transaction (`computeUnitLimit`, `computeUnitPrice`,
  `priorityFee`, `heapSize`, `loadedAccountsDataSizeLimit`), `estimateFee`, `resolveAccounts` to turn indices into
  `AccountMeta`s, and `toRequest` / `SolanaApi.decompileTransaction` to turn any transaction back into a request.
- **Address lookup tables**: `AddressLookupTableAccount.decode`, `SolanaApi.getAddressLookupTable`, and the
  `AddressLookupTableProgram` instructions. See [Lookup-table management](#lookup-table-management).

### RPC, submission and subscriptions

- **Provider**: `SolanaProvider` (built with `SolanaProvider.builder(url)` or `builder(SolanaCluster.DEVNET)`)
  implements `SolanaApi`, every documented Solana JSON-RPC method, with a per-call or default `Commitment` and the
  option types `SolanaReadConfig`, `SolanaAccountConfig` (`DataSlice`), `SolanaSendConfig`, `SolanaSimulationConfig`.
  Wrap it by delegation to add behaviour. See [Composing the provider](#composing-the-provider).
- **Filling and simulating**: `SolanaApi.fillTransaction` completes a request (latest blockhash, compute-unit price
  from `getRecentPrioritizationFees`, compute-unit limit from simulation) and compiles it; `simulateTransaction`
  accepts signed or unsigned transactions, raw bytes, or a request.
- **Submit and confirm**: `sendTransaction` returns a `PendingSolanaTransaction`; `confirmation()` (or
  `awaitConfirmation` / `confirmationAsync` on JVM) waits for a commitment and reports blockhash expiry or an
  invalidated durable nonce. See [Submitting and confirming](#submitting-and-confirming).
- **Reading transactions and blocks**: `getTransaction` returns `SolanaRPCTransaction`, which decodes every version
  (including unknown ones as `SolanaTxType.Unsupported`) with typed `SolanaRPCTransactionMeta`, `TransactionError`
  and `InstructionError`; `toSignedTransaction` rebuilds the signable form. See
  [Reading transactions from RPC](#reading-transactions-from-rpc).
- **Subscriptions**: `subscribeAccount`, `subscribeProgram`, `subscribeLogs`, `subscribeSignature`, `subscribeSlot`,
  `subscribeRoot`, `subscribeBlock`, `subscribeSlotsUpdates` and `subscribeVote`. See
  [Subscriptions and configuration](#subscriptions-and-configuration).
- **Batching**: shared `batchRequest` / `BatchRpcRequest` from ethers-rpc. See [Request batching](#request-batching).

### Built-in programs (`io.ethers.solana.instruction`)

- **System**: `SystemProgram` transfers, account creation, allocate/assign (also with seed), and nonce accounts.
  See [Memos, seeded accounts, and signature verification](#memos-seeded-accounts-and-signature-verification).
- **Tokens**: `TokenProgram` and `Token2022Program` (checked transfers, approvals, mint/burn, initialization,
  authorities, freeze/thaw, `syncNative`), `TokenAccount` / `TokenMint` decoding with `AccountInfo.toTokenAccount`,
  and `AssociatedTokenProgram` (including idempotent creation). See [Token instructions](#token-instructions) and
  [Idempotent associated token accounts](#idempotent-associated-token-accounts).
- **Others**: `ComputeBudgetProgram`, `AddressLookupTableProgram`, `MemoProgram`, and the signature-verification
  programs `Ed25519Program` and `Secp256k1Program`.
- **Custom instructions**: `Instruction(programId, keys, data)` with `AccountMeta`, an open class that typed
  instructions extend. See [Custom and typed instructions](#custom-and-typed-instructions).

### Program data: accounts, instructions, events and errors

These are the runtime of IDL-generated bindings, and usable by hand.

- **Borsh codec** (`io.ethers.solana.codec`): `BorshReader`, `BorshWriter`, `SolanaCodec`, `SolanaOption`,
  `SolanaDiscriminator`, with failures as `SolanaDecodeError`.
- **Accounts**: `SolanaAccountFactory` decodes, encodes and builds `getProgramAccounts` filters for one account type;
  `fetch` / `watch` return `SolanaAccount<T>` or a `SolanaAccountError`, `SolanaAccountFilter` queries and subscribes
  to all accounts of a type, `SolanaAccountSelection` fetches only some fields through a data slice, and
  `SolanaAccountDecoder.decodeAccount(s)` decodes any account of a program. See
  [Typed account results](#typed-account-results).
- **Instructions**: `SolanaInstructionDescriptor` encodes and decodes instruction data, `SolanaAccountsReader` assigns
  account roles, `SolanaRPCTransaction.executedInstructions` lists top-level and inner instructions with their
  `InstructionPosition`, and `decodeInstructions` decodes those of one program. `SolanaAccountResolver` derives the
  accounts an IDL describes. See [Resolving instruction accounts](#resolving-instruction-accounts).
- **Events**: `eventRecords` extracts emitted events (logs and Anchor self-CPI events) from a transaction, a
  simulation or a logs notification; `decodeEvents` and `SolanaEventDecoder` decode them, and `SolanaEventFilter`
  subscribes to one event type.
- **Errors and return data**: `programFailure` attributes a custom program error to the program that raised it,
  `SolanaProgramErrorDecoder` maps its code to a `SolanaProgramError`, and `decodeReturn` decodes instruction return
  data.
- **JSON form**: `SolanaJsonSerializer` and `SolanaJson` give program values a lossless JSON form. See
  [JSON form of IDL values](#json-form-of-idl-values).

### Utilities and platforms

- **Units**: `SolUnit` (`MICRO_LAMPORT`, `LAMPORT`, `SOL`). See [Unit conversion](#unit-conversion).
- **Errors as values**: building, decoding and RPC calls return `io.ethers.core.Result`; typed errors include
  `SolanaTransactionError`, `SolanaDecodingError`, `SolanaDecodeError` and `PendingSolanaTransaction.Error`.
- **Apple platforms**: `NSData` overloads of the byte-heavy entry points (keys, signing, PDA derivation, transaction
  and account decoding).

Generated, type-safe program bindings come from Anchor IDLs through `ethers-solana-idl` and the `ethersSolanaIdl`
extension of the Gradle plugin; see [More](#more).

## Kotlin

```kotlin
import io.ethers.solana.instruction.SystemProgram
import io.ethers.solana.providers.SolanaCluster
import io.ethers.solana.providers.SolanaProvider
import io.ethers.solana.signers.KeypairSigner
import io.ethers.solana.types.SolanaAddress
import io.ethers.solana.types.transaction.SolanaTxV0

// Run inside a coroutine. Supply your funded account's 32-byte seed and recipient.
suspend fun transfer(seed: ByteArray, recipient: SolanaAddress) {
    val provider = SolanaProvider.builder(SolanaCluster.DEVNET).build().unwrap()
    try {
        val signer = KeypairSigner.fromSeed(seed).unwrap()
        val latest = provider.getLatestBlockhash().send().unwrap().value
        val message = SolanaTxV0.compile(
            signer.publicKey, latest.blockhash,
            SystemProgram.transfer(signer.publicKey, recipient, 1_000L),
        ).unwrap()
        val transaction = message.sign(signer).unwrap()
        val pending = provider.sendTransaction(transaction).send().unwrap()
        println(pending.signature)
        println(pending.confirmation().unwrap().confirmationStatus)
    } finally {
        provider.close()
    }
}
```

`send()` suspends and returns `io.ethers.core.Result`; `unwrap()` explicitly opts into throwing on failure. The
same holds for anything that can fail to build or decode: `compile`, `create`, `deserialize`, `decode`,
`toRequest` and `resolveAccounts` all return a `Result` rather than throwing, so the failure is a value
you can inspect without paying for a stack trace. Signing mirrors the EVM `Signer`: `signMessage` and
`signTransaction` throw, while `trySignMessage` and `trySignTransaction` return a `Result`.
JVM/Android also expose inherited `sendAwait()` and `sendAsync()` members. Constructors and invalid local
transaction inputs fail immediately with `IllegalArgumentException`.

## Java

```java
var provider = SolanaProvider.builder(SolanaCluster.DEVNET).build().unwrap();
try {
    var signer = KeypairSigner.fromSeed(seed).unwrap();
    var latest = provider.getLatestBlockhash().sendAwait().unwrap().getValue();
    var instruction = SystemProgram.transfer(signer.getPublicKey(), recipient, 1_000L);
    var message = SolanaTxV0.compile(signer.getPublicKey(), latest.getBlockhash(), instruction).unwrap();
    var transaction = message.sign(signer).unwrap();
    var pending = provider.sendTransaction(transaction).sendAwait().unwrap();
    System.out.println(pending.getSignature());
    System.out.println(pending.awaitConfirmation().unwrap().getConfirmationStatus());
} finally {
    provider.close();
}
```

## Transaction types and signing

`SolanaTransaction` is the common interface. `SolanaTxLegacy`, `SolanaTxV0`, and `SolanaTxV1` implement
`SolanaTransactionUnsigned`; only v0 accepts address lookup tables. `SolanaTransactionSigned` holds the
unsigned payload in `tx` and delegates its common properties. There is no separate message hierarchy.

```kotlin
val unsigned = SolanaTxV0.compile(feePayer, blockhash, instructions).unwrap()
val builder = unsigned.signingBuilder().sign(alice) // SolanaTransactionSigned.Builder
val signed = builder.sign(bob).build().unwrap()     // Result; every slot must hold a valid signature
// Or collect external signatures with addSignature(address, signature), then call build().
// build() reports every empty and every failing slot at once, as SolanaTransactionError.UnsignedSlots.
```

`unsigned.sign(vararg signers)` requires all signers. The nested builder collects signatures for a fixed
unsigned payload; it is mutable, not thread-safe, and is not a transaction itself. `build()` returns an immutable
fully signed snapshot. Constructors and imports verify every supplied signature against its ordered signer slot.
A signed transaction's `id` is its first signature. Replacing the message or blockhash returns an unsigned
transaction and discards signatures; start a new builder for that payload.

- `serializeMessage()` produces only the Ed25519 signing payload, on any transaction state.
- `SolanaTransactionSigned.serialize()` produces a fully signed envelope accepted by typed `sendTransaction`.
- `serializeForSimulation()` produces an unsigned or fully signed envelope, with zeros for unsigned slots.
- `Builder.serializePartial()` explicitly exports an offline signature collection, also accepted by raw simulation.
- `SolanaTransactionUnsigned.deserializeMessage()` parses message bytes; `SolanaTransactionCompiled.deserialize()`
  parses an unsigned or fully signed envelope. `SolanaTransactionSigned.deserialize()` rejects incomplete
  envelopes, while `SolanaTransactionSigned.Builder.deserializePartial()` imports a collection for further
  signing. The envelope decoders also have Base64 counterparts.

### V1 transactions

`SolanaTxV1` implements [SIMD-0385](https://github.com/solana-foundation/solana-improvement-documents/blob/main/proposals/0385-transaction-v1.md).
It supports 4096-byte envelopes, at most 12 signatures, 64 inline accounts and 64 instructions, with
no address lookup tables. The first envelope byte is `0x81`; signatures follow the message without a
count prefix. Existing signing, partial-signature exchange, simulation, sending, and fee-query APIs work
with v1 without separate overloads.

```kotlin
val config = SolanaTransactionConfig(
    priorityFee = bigIntegerOf(5_000), // TOTAL lamports, not micro-lamports per compute unit
    computeUnitLimit = 20_000,
    loadedAccountsDataSizeLimit = 65_536,
    heapSize = 65_536,
)
val unsigned = SolanaTxV1.compile(feePayer, blockhash, instructions, config).unwrap()
val signed = unsigned.sign(signer).unwrap()
val simulation = provider.simulateTransaction(signed).send().unwrap()
```

The config parameter is required to make resource requests explicit. A null field omits that request;
zero is separately representable on the wire. Unset compute/data limits and priority fee mean zero, while
unset heap size means 32 KiB. Heap requests must be multiples of 1 KiB within 32..256 KiB. ComputeBudget
instructions are preserved but do not configure v1 transactions; set the inline config instead. Local
fee estimates use its total priority fee; `getFeeForMessage` remains authoritative. `withConfig` creates
a new unsigned payload requiring new signatures, just like changing the blockhash.

Sending requires the target cluster's `enable_tx_v1` feature gate
(`txv1aq4pp281K9um3tnPgkfX8UqtFT6wcVW3hNezGLL`) to be active. Check with
`solana -u <cluster> feature status <feature-address>` before use. Support in this library does not imply
cluster activation. Send/simulation RPC requests use base64, including envelopes larger than 1232 bytes.
See the [Solana v1 integration guide](https://github.com/solana-foundation/solana-dev-skill/blob/main/skills/solana-dev/references/transactions-v1.md).

## Reading transactions from RPC

Chain-level values and transaction/API families use explicit Solana names: `SolanaSignature`,
`SolanaBlockhash`, and `SolanaRPCTransaction` (with its `SolanaRPC*` components). Node queries return
`SolanaNodeVersion` and `SolanaNodeHealth`. These names coexist with EVM types without import aliases.
Protocol-specific components such as `AccountMeta`, `MessageInstruction`, `InnerInstructions`, and
`LoadedAddresses` keep their shorter names.

```kotlin
val transaction = provider.getTransaction(signature).send().unwrap() // SolanaRPCTransaction?
if (transaction != null) {
    val type = transaction.type // Legacy, V0, V1, or Unsupported(version); never null
    val signatures = transaction.transaction.signatures // List<SolanaSignature>
    val message = transaction.transaction.message // SolanaRPCMessage
    val accounts = transaction.accounts // List<SolanaAddress>, same as message.accountKeys
    val instructionData = message.instructions.firstOrNull()?.data // SolanaBytes?
    val fee = transaction.meta?.fee // BigInteger? (lamports)
    val extra = transaction.otherFields // fields introduced by newer validators
}
```

`SolanaRPCTransaction` is deliberately separate from the signable transaction hierarchy, but implements the
read-only `SolanaTransaction` interface, so `header`, `accounts`, `recentBlockhash`, `instructions` and
`addressLookupTables` read the same as on a built transaction. Its `slot`, `blockTime`, and `type` are exposed
directly; `signatures` and `message` live in the nested `transaction` payload, which preserves the RPC JSON
structure. The message contains typed fields: account addresses, blockhash, header, instructions, and lookup
tables. `meta` is a
`SolanaRPCTransactionMeta` with typed fees, balances, token balances, logs, inner instructions, loaded addresses,
return data, rewards, compute/cost units, and extensible errors (including instruction indices and custom codes).
Instruction and return data are decoded to `SolanaBytes`. Compiled instruction `accounts` are integer indices.
The provider requests compiled `json`, so these models do not contain parsed/binary/accounts payload variants.
V1's `message.transactionConfig` is decoded as `SolanaTransactionConfig`, shared with the signable payload;
it is null for legacy/v0. Its nullable fields represent omitted inline requests, not missing decoding support.
Unknown config fields are retained in `otherFields` when reading; constructing a signable v1 payload rejects
these fields rather than silently dropping requests whose binary encoding is not supported.
Metadata amounts use `BigInteger`, signed reward changes use `Long`, and JSON token UI amounts use `BigDecimal`
without introducing additional floating-point rounding. Prefer the integer token amount and decimals for arithmetic.

Each concrete model has its own serializer and typed constructor properties. Shared `TokenAmount`,
`TokenBalance`, `ReturnData`, `AccountInfo`, `InnerInstructions`, and `LoadedAddresses` are reused wherever
their wire structures match. `TransactionError` and `InstructionError` model the runtime's named and
parameterized variants; unknown future errors retain their JSON. `RewardType` retains unknown string values.

Known fields are decoded even for unsupported numeric versions. Required fields are non-null and missing
required values fail decoding. Nullable fields represent genuinely unavailable data, such as `blockTime`,
`meta`, recording-dependent metadata, and token UI amounts. Missing legacy address-table lookups become
an empty list. An omitted version means legacy, matching validator output; explicit null or malformed
versions are rejected.

Extensible response objects preserve unknown keys in `otherFields`. A shared serializer adapter delegates
known properties to generated serializers and flattens unknown keys back into the wire object, retaining
numeric precision. Serialization uses the model's current property values; defaults may normalize omitted
versus explicit-null fields rather than reproduce the original JSON text. Unknown keys cannot override
known properties. Malformed base58, signature lengths, and out-of-range quantities are rejected; reading
does not perform binary message sanitization or cryptographic signature verification.

`getTransaction` requests `json` encoding and defaults `maxSupportedTransactionVersion` to `255`, the full
unsigned-byte range accepted by the [RPC configuration](https://github.com/anza-xyz/agave/blob/v3.1.8/rpc-client-types/src/config.rs).
This is a read ceiling, not a claim that every version is signable. Pass a lower ceiling explicitly if needed.
Only confirmed/finalized commitment is supported. A missing transaction returns null; RPC errors remain
errors. Forward-compatible decoding cannot guarantee node support, history availability, or compatibility
with future changes to the RPC envelope itself. See [Solana transaction versioning](https://solana.com/developers/cookbook/transactions/versions).

## Binary values

`SolanaBytes` is an immutable binary value with content-based equality and hashing. Its factories and
`toByteArray()` do not share mutable arrays with callers. Text encodings are always explicit:

```kotlin
val bytes = SolanaBytes.fromBytes(byteArrayOf(1, 2, 3))
bytes.toBase58() // "Ldp"
bytes.toBase64() // "AQID"
bytes.toHex()    // "010203" (lowercase, no prefix)
bytes.toString() // "SolanaBytes(size=3)" (diagnostic only)
val decoded = SolanaBytes.fromBase58("Ldp").unwrap()
val slice = bytes.slice(0, 2) // end index is exclusive
```

`fromHex()` accepts an optional `0x`/`0X` prefix and rejects odd-length input. There is no default JSON
serializer: `Base58BytesSerializer` encodes instruction data, while `Base64TupleBytesSerializer` encodes
return/account data as `["AQID", "base64"]`. Existing byte-array transaction and cryptographic boundaries
remain unchanged; use `toByteArray()` or `copyInto()` to pass bytes across those boundaries.

## Composing the provider

`SolanaApi` is the full RPC surface and `SolanaProvider` implements it, the same split as the EVM
`Middleware` and `Provider`. Customize behaviour by delegating to the layer beneath:

```kotlin
class RetryingApi(override val inner: SolanaApi) : SolanaApi by inner {
    override fun getBalance(address: SolanaAddress): RpcRequest<ContextValue<BigInteger>, RpcError> =
        getBalance(address, defaultCommitment)

    override fun getBalance(address: SolanaAddress, commitment: Commitment) =
        inner.getBalance(address, commitment).map { ... }
}
```

Override **every** overload of a call you intend to intercept. Kotlin generates a forwarder for each
member the class does not override, so an un-overridden `getBalance(address)` resolves against `inner`
and reaches `inner`'s two-argument version rather than yours - the interception silently does not
happen. The same applies to the EVM `Middleware`.

Subscriptions are declared on `SolanaApi` and implemented by `SolanaProvider`, so a delegating layer
keeps them. `inner` walks one layer down and `provider` reaches the bottom of the chain, which owns
the WebSocket client; an implementation with no provider beneath it throws when subscribing rather
than silently doing nothing.

## Submitting and confirming

Waiting for the cluster to accept a transaction is its own step, because Solana gives a definite
negative answer that EVM has no equivalent of: a transaction is valid only while its blockhash is,
roughly a minute, after which it can never land.

```kotlin
val pending = provider.sendTransaction(signed).send().unwrap() // PendingSolanaTransaction
pending.signature                                              // what the RPC answered

val status = pending.confirmation().unwrap()                   // suspend; also confirmation(FINALIZED)
if (!status.isSuccess) println("landed but failed: ${status.err}")
```

`sendTransaction` answers with the handle rather than the bare signature, as the EVM
`sendRawTransaction` answers with a `PendingTransaction`. It carries the transaction's own blockhash,
so the wait ends as soon as the answer is known either way rather than running out a timeout. Raw
bytes work too, since the blockhash is recovered from them where they decode. To track a transaction
submitted elsewhere, construct one from its signature:
`PendingSolanaTransaction(signature, provider, blockhash)`.

JVM and Android also get blocking and future variants, like the EVM `PendingInclusion`:

```kotlin
pending.awaitConfirmation()      // blocks the calling thread
pending.confirmationAsync()      // CompletableFuture
```

A transaction that lands and then fails on chain is returned, not raised - it was included, and
`SignatureStatus.err` says why it failed. Only never landing is an error: `Expired` when the blockhash
is gone, `NonceInvalidated` when a durable-nonce transaction's nonce has advanced, `TimedOut` when there
was no blockhash to prove it, and `Rpc` when status polling itself failed. A submission the node rejects fails at
`send()` as any other RPC call does, so there is no transaction to track.

Submission options mirror the RPC's own:

```kotlin
provider.sendTransaction(signed, SolanaSendConfig(skipPreflight = true, maxRetries = 3))
```

## Request batching

Batching is provided by the shared JSON-RPC layer and is generic over `RpcRequest`, so Solana calls
batch exactly as EVM ones do - there is no Solana-specific API to learn. Unrelated calls leave the
client as a single JSON-RPC array:

```kotlin
val batch = batchRequest(
    provider.getBalance(address),
    provider.getHealth(),
    provider.getVersion(),
).awaitSuspend().unwrap()

println(batch.response1.value) // lamports
```

Each call carries its own result and its own error: a node rejecting one of them leaves the rest
intact, so unwrap them individually when partial success is acceptable.

```kotlin
val batch = batchRequest(provider.getBalance(address), provider.getHealth()).awaitSuspend()
batch.response1.unwrap().value   // succeeded
batch.response2.unwrapError()    // this one did not
```

`BatchRpcRequest` is also available directly when the call count is dynamic, as on the EVM side.

## Subscriptions and configuration

For private endpoints, supply the WebSocket URL explicitly:

```kotlin
val provider = SolanaProvider.builder("https://your-rpc.example")
    .webSocketUrl("wss://your-rpc.example")
    .defaultCommitment(Commitment.CONFIRMED)
    .config(RpcClientConfig().requestHeaders(mapOf("Authorization" to "Bearer ...")))
    .build().unwrap()
val stream = provider.subscribeLogs(LogsFilter.Mentions(publicKey)).send().unwrap()
// Consume using the ChannelReceiver API. Closing the stream unsubscribes.
stream.close()
provider.close()
```

The builder configures Solana subscription routing without modifying the supplied `RpcClientConfig`.
When constructing a `WsClient` directly, set
`RpcClientConfig().subscriptionDescriptor(SolanaSubscriptionDescriptor)`. Low-level `subscribe` calls
take the stream name first (for example, `arrayOf("slot")`); the descriptor converts it into Solana's
RPC method and removes the name from the wire parameters. Ethereum remains the default for other clients.

Streams cover accounts, program accounts (data-size/memcmp filters), logs, signatures, slots, roots, blocks,
slot updates, and votes. Block and vote streams are unstable and only served by validators started with
`--rpc-pubsub-enable-block-subscription` / `--rpc-pubsub-enable-vote-subscription`, which most public endpoints
are not.
Signature streams return `ContextValue<SignatureNotification>`: `context` contains the slot and optional
API version, while `value` is an optional `Received` event followed by a terminal `Status(err)` event.
The stream closes after the status event. Read queued events
even when a stream reports closed. Reconnects restore active subscriptions by default but do not replay missed
events; change this through `RpcClientConfig.resubscribeOnReconnect(false)`. HTTP-only providers report an
unsupported-method error for subscriptions. A provider owns its RPC clients, but the shared Ktor client's
lifecycle remains governed by the existing transport configuration.

RPC convenience overloads live in `SolanaApi` and are inherited by `SolanaProvider`. Java callers can
use the default-commitment overloads through either type, including custom `SolanaApi` implementations.

The immutable `defaultCommitment` defaults to `FINALIZED` and can be set in the constructor or builder.
Commitment-aware RPC methods and subscriptions accept an optional, non-null `commitment` argument:

```kotlin
val provider = SolanaProvider(client, defaultCommitment = Commitment.CONFIRMED)
provider.getBalance(address) // Uses the provider default
provider.getBalance(address, commitment = Commitment.FINALIZED) // Only this request
provider.subscribeAccount(address, commitment = Commitment.PROCESSED)
```

Overrides do not change the provider default or other requests. Method-specific restrictions still apply:
for example, a `PROCESSED` default cannot be used for `getTransaction` without an explicit supported override.
For submission, `preflightCommitment` controls preflight simulation, not confirmation waiting; it also
defaults to `defaultCommitment`. No Ethereum chain-ID lookup is performed. Construction does not guarantee
that an endpoint is reachable.

RPC methods retain the node's result shape: contextual responses expose both `context` and `value`,
object responses remain typed objects (for example, `getIdentity` returns `SolanaNodeIdentity`), and
scalar responses stay scalar. Extracting only the value is an explicit caller choice:

```kotlin
val balance = provider.getBalance(address).send().unwrap()
val lamports = balance.value
val slot = balance.context.slot
val apiVersion = balance.context.apiVersion // Optional on older nodes
```

## Unit conversion

`SolUnit` follows `EthUnit`'s decimals-based API, with `MICRO_LAMPORT`, `LAMPORT`, and `SOL` constants.
Each supports `to...`, `from...`, and `convert(amount, toUnit)` methods accepting `Int`, `Long`, `Double`,
`String`, `BigInteger`, and `BigDecimal`, returning `BigDecimal`.

```kotlin
val lamports = SolUnit.SOL.toLamports("1.000000001").toBigIntegerExact()
val sol = SolUnit.LAMPORT.toSol(lamports)
val priorityPrice = SolUnit.MICRO_LAMPORT.fromLamports("0.5") // 500000 micro-lamports
```

Decimals are relative to a micro-lamport: `MICRO_LAMPORT = SolUnit(0)`, `LAMPORT = SolUnit(6)`, and
`SOL = SolUnit(15)`. This preserves fractional-lamport priority-fee precision; decimal conversions truncate
towards zero below one micro-lamport. Use strings or `BigDecimal` for precise decimal inputs, and
`toBigIntegerExact()` when an API requires whole lamports. Unit conversion permits negative and arbitrarily
large values; transaction instruction types validate unsigned amounts, while RPC calls defer range validation to the node.

## Typed account results

IDL-generated account types provide `fetch`, `watch`, and `filter` helpers. A successful result contains
`SolanaAccount<T>` with non-null decoded data, raw account information, address, and slot context.
An account that cannot be returned is an explicit result failure:

- `SolanaAccountError.Missing` retains the requested address and slot context.
- `SolanaAccountError.Decode` retains the address, slot context, raw account information, and decode error,
  including unexpected-owner and discriminator errors.

A single `fetch(...).send()` returns `Result<SolanaAccount<T>, SolanaAccountError>`, including an `Rpc`
error if the request fails. Batch fetches return an ordered list of per-account results; `filter().query()`
returns per-account results plus the query context, including when no accounts match. RPC failures fail
these requests, while missing or undecodable accounts remain individual results.

Both `watch()` and `filter().subscribe()` deliver `Result<SolanaAccount<T>, SolanaAccountError>` items.
Handle each result explicitly: failures are delivered without ending the subscription or skipping the
notification. For example, with a generated `Vault` account type, inside a coroutine:

```kotlin
val updates = Vault.watch(provider, vaultAddress).send().unwrap()
try {
    while (true) {
        val update = updates.receive() ?: break
        when (update) {
            is Result.Success -> println(update.value.data)
            is Result.Failure -> println(update.error)
        }
    }
} finally {
    updates.close()
}
```

Import `io.ethers.core.Result`. When migrating batch/query consumers, handle each element's result
before accessing `.data`. Subscriptions do not provide an initial snapshot or guarantee every intermediate
change; the application still coordinates snapshots, reconnect recovery, and multi-account state.

## Resolving instruction accounts

IDL-generated instruction builders derive the accounts their IDL says how to derive, as part of building the
instruction. Every builder returns the instruction's typed class, such as `Program.Instruction.Withdraw`, which is also
the class decoding returns. It extends `Instruction`, so a transaction takes it as it is, and it holds the resolved
`accounts`, the `args` and the `remainingAccounts`.

- **Without RPC.** `Program.ix(user = me, args = args)` takes each account as a parameter. It derives fixed addresses and
  PDAs seeded by constants, arguments and other accounts' addresses when you pass null.
- **With RPC.** Where some account can only come from on-chain data, through Anchor `relations` (`has_one`) or seeds
  that read another account's data, `Program.resolveIx(api, ...)` also resolves it.
- **Reuse.** You can pass `Program.ix(built.accounts, args)` to build further instructions without RPC. Fixed addresses
  and PDAs never change. Accounts read from on-chain data are only valid while that data is unchanged.

Underneath, `SolanaAccountResolver` fetches each round of accounts in one `getMultipleAccounts` request, and no round
reads older state than the one before. Accounts you pass are used as given and never re-derived. Each failure is a
typed `SolanaAccountResolutionError`:

- a missing account;
- an account that does not exist on chain;
- an account with the wrong owner or account type;
- undecodable data;
- ambiguous relations;
- invalid seeds;
- a dependency cycle, with its path.

See the `ethers-abigen-plugin` README for the rules.

## IDL constants

Each `constants[]` entry of an IDL becomes a member of the generated program object. Primitives become
`const val` where Kotlin allows it. Values of every other type are `@JvmField val`s: `u64` and wider integers,
pubkeys, bytes, arrays, vecs, options, and defined structs and enums (aliases resolve to their target):

| Rust type | IDL value (`Debug` output) | Generated Kotlin |
| --- | --- | --- |
| `[u16; 3]` | `[1, 2, 3]` | `listOf<Int>(1, 2, 3)` |
| `[u8; 4]` | `[1, 2, 3, 4]` | `SolanaBytes.fromHex("01020304").unwrap()` |
| `Option<u64>` | `Some(5)` / `None` | `BigInteger("5")` / `null` |
| `Option<Option<bool>>` | `Some(None)` | `SolanaOption.Some<Boolean?>(null)` |
| `Point` | `Point { x: 1, y: -2 }` | `Point(x = 1, y = -2)` |
| `Kind` | `Tuple(7, -300)` | `Kind.Tuple(7, -300)` |

Anchor writes each value as the Rust `Debug` output of the constant (`format!("{:?}", value)`), so the generator
reads only the literal forms `Debug` produces and checks them against the declared type. Legacy IDLs that record
the source tokens (`Some (5)`, `1_000u32`) read the same way. A constant whose value does not match the declared
type exactly is not generated: integers out of range, arrays of the wrong length, a missing, extra or reordered
struct field, an unknown variant, or an invalid address. Nor is anything that is not a literal, such as an
expression, a cast, a path or a reference to another constant. Legacy IDLs can record those as unevaluated source
text, and the generator never evaluates them. Such a constant is reported as a warning and left out, or fails
strict generation; see "Declarations that cannot be generated" in the `ethers-abigen-plugin` README.

## Custom and typed instructions

`Instruction(programId, keys, data)` invokes any program. It is an open class, so a typed instruction
can extend it, compute the wire fields from its own accounts and arguments, and be passed to every
API that takes an `Instruction`:

```kotlin
class Withdraw(val authority: SolanaAddress, val vault: SolanaAddress, val amount: Long) :
    Instruction(PROGRAM_ID, listOf(AccountMeta.signer(authority), AccountMeta.writable(vault)), encode(amount))

SolanaTransactionRequest { instruction(Withdraw(authority, vault, 100)) }
```

`programId`, `keys` and `data` are final, so a subclass cannot change the bytes it compiles to.
Equality is by wire content: a subclass equals a plain `Instruction` with the same three fields, and
`copy(...)` returns a plain `Instruction`. Only `toString` can be overridden.

## JSON form of IDL values

One line in the Gradle build turns it on, with nothing else to set up:

```kotlin
ethersSolanaIdl {
    kotlinxSerialization = true
}
```

Every struct, enum, event and instruction arguments class then gets a nested `JsonSerializer`, a
`SolanaJsonSerializer`, which its `@Serializable` annotation names, and the plugin adds the kotlinx.serialization
compiler plugin to the project's Kotlin compilations so `Json` finds it (see the
[plugin README](../ethers-abigen-plugin/README.md#solana-program-bindings)). This JSON form is entirely separate from the Borsh and zero-copy
codecs, which do not change. It never routes a value through a JSON double, so it round-trips losslessly:

| IDL type | JSON |
|----------|------|
| `bool` | `true` / `false` |
| `u8`, `u16`, `u32`, `i8`, `i16`, `i32` | JSON integer, e.g. `255` |
| `u64`, `i64`, `u128`, `i128`, `u256`, `i256` | canonical decimal string, e.g. `"-170141183460469231731687303715884105728"` |
| `f32`, `f64` | shortest JSON number that reads back exactly, or `"NaN"`, `"Infinity"`, `"-Infinity"` |
| `string` | JSON string |
| `pubkey` | base58 string |
| `bytes`, `[u8; N]` | standard padded base64 string; a fixed array must decode to exactly N bytes |
| `Vec<T>`, `[T; N]` (including `Vec<u8>`) | JSON array; a fixed array must have exactly N elements |
| `Option<T>` | `null` for none, otherwise the value; an absent field is none too |
| `Option<Option<T>>` | `null`, or the outer some as a one-element array: `[null]`, `[1]` |
| struct with named fields | object keyed by the IDL field names as declared, e.g. `fee_bps`, in declaration order |
| tuple struct | array of its fields |
| struct without fields | `{}` |
| enum variant without fields | its IDL name as a string: `"Bid"` |
| enum variant with fields | `{"Name": {...}}` for named fields, `{"Name": [...]}` for tuple fields |
| type alias | the form of its target |

Enum tags are the IDL variant names, so variants of the same shape stay distinct. Decoding is strict: wrong types,
out-of-range values, non-canonical decimals (`"01"`, `"+1"`, `"-0"`), missing non-option fields and wrong-length
arrays fail with a `SolanaJsonException` whose `path`, such as `sides[1].Limit[0]`, locates the value. Unknown object
keys fail unless the `Json` instance sets `ignoreUnknownKeys`. Encoding a value its IDL type cannot hold, such as a
negative `u64`, throws `IllegalArgumentException`, as the binary codec does. Zero-copy padding is not represented.

An event's JSON holds its payload fields only, as its binary encoding does. Its `JsonSerializer` decodes with a
standalone context for the program's address, and `withContext(context)` returns a serializer that attaches another.

```kotlin
val json = Json.encodeToString(pool)
val decoded = Json.decodeFromString<Clmm.PoolState>(json)
val pools = Json.decodeFromString<List<Clmm.PoolState>>(array)
```

The serializers support JSON only; another format fails with a `SerializationException`. Bindings generated without the
Gradle plugin, such as with the CLI's `--kotlinx-serialization <program>`, need the
`org.jetbrains.kotlin.plugin.serialization` plugin for this lookup, or name the serializer explicitly:
`Json.encodeToString(Clmm.PoolState.JsonSerializer, pool)`.

## Idempotent associated token accounts

Use `AssociatedTokenProgram.createAccountIdempotent(payer, owner, mint)` to derive the SPL Token
associated account and create it only if needed. For Token-2022, use
`createToken2022AccountIdempotent(payer, owner, mint)`. Both also accept an explicit ATA address as
`(payer, associatedToken, owner, mint)`. An existing matching account succeeds unchanged; an
incompatible account still fails on-chain. These methods build instructions and do not send transactions.

## Memos, seeded accounts, and signature verification

```kotlin
val memo = MemoProgram.memo("Invoice 123", listOf(payer))
val seeded = SolanaAddress.createWithSeed(base, "vault", ownerProgram)
val create = SystemProgram.createAccountWithSeed(
    payer, seeded, base, "vault", rentLamports, accountSpace, ownerProgram,
)
val authorize = SystemProgram.authorizeNonceAccount(nonceAccount, currentAuthority, newAuthority)
val verify = Ed25519Program.verify(signer.publicKey, message, signer.signMessage(message))
```

Memo signers are optional; when supplied they must sign the transaction. Seed strings may contain
at most 32 UTF-8 bytes. Seeded addresses are distinct from PDAs and use the base account's signature.
`allocateWithSeed`, `assignWithSeed`, and `transferWithSeed` also validate the supplied derived address.
`upgradeNonceAccount` builds the legacy nonce-format upgrade instruction.

`Ed25519Program.verify` embeds a detached signature and exact message bytes. `Secp256k1Program.verify`
accepts a 20-byte Ethereum address, message, compact 64-byte `r || s` signature, recovery ID (0–3),
and the verification instruction's **final zero-based instruction index**. `verifyWithPublicKey`
instead accepts a 64-byte uncompressed `X || Y` public key, without the `04` prefix.

Secp256k1 verifies against `keccak256(message)` without adding an Ethereum personal-sign prefix.
Supply the complete prefixed message yourself when verifying a personal-sign signature, and convert
Ethereum `v` to a recovery ID before calling the builder. Both helpers build a single-signature
verification instruction; they do not check signature validity locally or add transaction signers.

Ed25519 references its own instruction automatically. Secp256k1 requires an explicit index: count
any nonce advance and generated compute-budget instructions when choosing it. Compilation does not
relocate these references, so finalize the instruction order before building the verification
instruction. The transaction must still fit the selected version's size limits.

## Token instructions

`TokenProgram` supports checked transfers, approvals, minting and burning, revocation, closing accounts,
mint/account/multisig initialization, authority changes, freeze/thaw, and wrapped-SOL synchronization.
`Token2022Program` exposes the same base operations using the Token-2022 program ID; extension-specific
initialization and additional accounts remain the caller's responsibility.

Prefer `initializeMint2`, `initializeAccount3`, and `initializeMultisig2` when initializing allocated
accounts without passing the rent sysvar. Include initialization in the same transaction as account
creation. For associated accounts, use the ATA helpers above instead of allocating manually.

```kotlin
val initialize = TokenProgram.initializeMint2(mint, 6, mintAuthority, freezeAuthority)
val removeMintAuthority = TokenProgram.setAuthority(
    mint, mintAuthority, TokenAuthorityType.MINT_TOKENS, null,
)
val syncWrappedSol = TokenProgram.syncNative(wrappedSolAccount)
```

Authority-controlled instructions accept optional multisig `signers`: the authority account itself
does not sign when this list is supplied. Multisig initialization accepts 1–11 members and a threshold.

## Lookup-table management

`AddressLookupTableProgram` builds creation, extension, freeze, deactivation, and close instructions.
Creation derives the table address from the authority and recent slot and returns both the address
and instruction. Only the payer must sign creation; subsequent management requires the authority.

```kotlin
val (tableAddress, create) = AddressLookupTableProgram.createLookupTable(authority, payer, recentSlot)
val extend = AddressLookupTableProgram.extendLookupTable(tableAddress, authority, addresses, payer)
```

Obtain a recent slot from the provider and include these instructions in a transaction. Extension's
payer is optional when the table already has sufficient lamports. Split large address lists into
transactions that fit the packet limit; a table can hold at most 256 addresses. Newly appended
addresses become usable in a later slot. Fetch the resulting account with `getAddressLookupTable`
and pass it to `compileV0` to use it.

`freezeLookupTable` permanently makes a nonempty table immutable, preventing extension and closure.
For reclaimable tables, use `deactivateLookupTable`, wait for the on-chain cooldown, then
`closeLookupTable(tableAddress, authority, recipient)` to recover rent. These helpers build
instructions without fetching state or submitting transactions.

## Durable-nonce requests

For durable-nonce requests, use `durableNonce(nonceAccount, authority, nonce)`:

```kotlin
val request = SolanaTransactionRequest {
    feePayer(payer)
    durableNonce(nonceAccount, authority, nonce)
    instruction(SystemProgram.transfer(payer, recipient, 1_000L))
    computeUnitLimit(200_000)
}
```

Supply the nonce value read from the account; the builder does not fetch it. It sets the blockhash and
prepends the advance instruction, replacing an existing leading advance on repeated calls. The nonce
authority must sign along with any other required signers. Legacy/v0 compilation inserts generated
compute-budget instructions immediately after the advance. V1 retains the instruction order and encodes
its compute settings inline. You can also construct the leading advance instruction manually.

## Ported capabilities

Reference: [sol4k a166edd854a7198553fdafe9a5051a400d70b121](https://github.com/sol4k/sol4k/tree/a166edd854a7198553fdafe9a5051a400d70b121).

| Upstream capability | ethers-solana API |
| --- | --- |
| Keys, detached signing, verification | `SolanaAddress`, `SolanaSignature`, `SolanaSigner`, `KeypairSigner` |
| PDA / associated token address derivation | `SolanaAddress.createProgramAddress`, `findProgramAddress`, `findAssociatedTokenAddress` |
| Legacy/v0 messages and lookup tables | `SolanaTxLegacy`, `SolanaTxV0`, `AddressLookupTableAccount` |
| Build, sign, import/export transactions | `SolanaTransactionUnsigned`, `SolanaTransactionSigned.Builder`, `SolanaTransactionSigned` |
| Read transactions, including unsupported versions | `getTransaction`, `SolanaRPCTransaction`, `SolanaTxType.Unsupported` |
| SOL, SPL, Token-2022, associated accounts, compute budget | `SystemProgram`, `TokenProgram`, `Token2022Program`, `AssociatedTokenProgram`, `ComputeBudgetProgram` |
| Arbitrary program instructions | `Instruction(programId, keys, data)` |
| Build a transaction across versions | `SolanaTransactionRequest`, `compileLegacy`/`compileV0`/`compileV1` |
| Shrink a v0 transaction with lookup tables | `getAddressLookupTable`, `AddressLookupTableAccount.decode`, automatic table selection in `compileV0` |
| Create, extend, freeze, deactivate and close lookup tables | `AddressLookupTableProgram` |
| Read token balances without a call per account | `getTokenAccountsByOwner`, `AccountInfo.toTokenAccount` |
| Read a mint's supply, decimals and authorities | `TokenMint.decode` |
| Read part of a large account, or refuse a stale one | `SolanaAccountConfig`, `DataSlice`, `minContextSlot` |
| Know the slot an account snapshot came from | every account read returns `ContextValue`, `RpcContext.slot` |
| Read a block's leader and rent rewards | `getBlock(slot, details, commitment, rewards = true)`, `SolanaBlock.rewards` |
| Simulate with options, or fill and compile a request | `simulateTransaction(request, ...)`, `SolanaSimulationConfig`, `fillTransaction` |
| Rebuild a transaction from an RPC response | `SolanaRPCMessage.toTransaction`, `SolanaRPCTransaction.toSignedTransaction` |
| Compile or decode without throwing | `compile`, `deserialize`, `deserializeMessage` — every one returns `Result<_, SolanaTransactionError>` |
| Unit conversion / fee estimation | `SolUnit`, `SolanaTransaction.estimateFee` |
| Read a transaction's compute budget, any version | `computeUnitLimit`, `computeUnitPrice`, `priorityFee`, `heapSize`, `loadedAccountsDataSizeLimit` |
| Read any transaction the same way, built or fetched | `SolanaTransaction`, implemented by `SolanaTransactionCompiled` and `SolanaRPCTransaction` |
| Turn any transaction back into a request | `SolanaTransaction.toRequest`, `SolanaApi.decompileTransaction` |
| Resolve a transaction's account indices to addresses and flags | `SolanaTransaction.resolveAccounts` |
| Every documented JSON-RPC method and subscription | `SolanaApi` / `SolanaProvider` |
| Submit and wait for confirmation | `sendTransaction`, `PendingSolanaTransaction`, `SignatureStatus`, `SolanaSendConfig` |
| Read program and token accounts | `getProgramAccounts`, `getTokenAccountsByOwner`, `ProgramAccount` |
| Cluster, validators and leader schedule | `getClusterNodes`, `getVoteAccounts`, `getLeaderSchedule`, `getSlotLeaders`, `getEpochSchedule` |
| Supply, inflation and staking | `getSupply`, `getInflationRate`, `getInflationReward`, `getStakeMinimumDelegation` |
| Read slots and blocks | `getSlot`, `getBlockHeight`, `getBlocks`, `getBlock`, `SolanaBlock` |
| Account, nonce and token instructions | `SystemProgram`, `TokenProgram`, `Token2022Program` |
| Batch unrelated calls into one round trip | `batchRequest`, `BatchRpcRequest` (shared with EVM) |
| Additional WebSocket support | `subscribeAccount`, `subscribeProgram`, `subscribeLogs`, `subscribeSignature`, `subscribeSlot`, `subscribeRoot`, `subscribeBlock`, `subscribeSlotsUpdates`, `subscribeVote` |

RPC coverage beyond the rows above: `getAccountInfo`, `getBalance`, `getBlockCommitment`, `getBlockProduction`,
`getBlockTime`, `getBlocksWithLimit`, `getEpochInfo`, `getFeeForMessage`, `getFirstAvailableBlock`, `getGenesisHash`,
`getHealth`, `getHighestSnapshotSlot`, `getIdentity`, `getInflationGovernor`, `getLargestAccounts`,
`getLatestBlockhash`, `getMaxRetransmitSlot`, `getMaxShredInsertSlot`, `getMinimumBalanceForRentExemption`,
`getMultipleAccounts`, `getRecentPerformanceSamples`, `getRecentPrioritizationFees`, `getSignatureStatuses`,
`getSignaturesForAddress`, `getSlotLeader`, `getTokenAccountBalance`, `getTokenAccountsByDelegate`,
`getTokenLargestAccounts`, `getTokenSupply`, `getTransactionCount`, `getVersion`, `isBlockhashValid`,
`minimumLedgerSlot`, and `requestAirdrop`.

## Migration notes

- Imports move from `org.sol4k` to `io.ethers.solana` packages. This is capability parity, not source compatibility.
- RPC functions construct lazy requests. Call `send`, `sendAwait`, or `sendAsync` to execute them. They also batch
  using the existing `BatchRpcRequest` API.
- Contextual responses retain `context.slot`; latest blockhash responses retain `lastValidBlockHeight`.
  Transaction submission does not automatically wait for confirmation or retry expired blockhashes.
- Use `fromSeed` for 32-byte seeds and `fromSecretKey` for validated 64-byte seed/public-key pairs. Secret exports
  and public byte arrays are copied. JVM/Android use TweetNaCl; Apple uses cryptography-kotlin/OpenSSL Ed25519.
- Monetary and other unsigned 64-bit quantities use the repository's multiplatform `BigInteger`, not signed
  `Long` or floating point. Request quantities are decimal JSON numbers; token amounts retain their RPC string encoding.
- Account data is explicitly requested as base64. Simulation `err` is retained as structured JSON in a successful
  RPC result, with nullable logs supported.
- Choose `SolanaTxLegacy.compile`, `SolanaTxV0.compile`, or `SolanaTxV1.compile` explicitly, or let
  `SolanaTransactionRequest.compile` pick legacy or v0. Only v0 exposes lookup-table arguments; compiling takes table
  contents from the caller (fetch them with `getAddressLookupTable`). Only `decompileTransaction` fetches tables itself.
- Transactions and `SolanaTransactionRequest` are immutable; signing builders mutate their signature collection, and
  `SolanaTransactionRequest.Builder` (or `copy { }`) derives changed requests. Message changes discard signatures.
  Signed transaction construction requires all signatures; partial import/export is explicit. Unknown versions, malformed
  lengths/indices, and invalid signatures are rejected by binary transaction decoders. RPC transaction reads
  are separate and preserve unsupported versions without binary decoding or signature verification.
- RPC calls forward parameters without local validation. Raw transaction bytes, numeric ranges, history options,
  and subscription filters are validated by the node; rejection is returned as an `RpcError`, not a local
  argument exception. Typed transaction construction still enforces version-specific envelope sizes and signatures.
- PDA seeds may be arbitrary bytes. Seed bounds and bump zero are handled. Compute-unit-limit instructions encode
  their payload as u32 (correcting the upstream u64 encoding).
- Legacy/v0 offline fee estimation requires an explicit compute-unit limit when a nonzero unit price is set. V1
  instead uses the total lamport priority fee in its config. Use
  `getFeeForMessage` for a node-calculated fee that accounts for runtime defaults.
- Token-2022 helpers cover the same checked-transfer capabilities as sol4k. Extensions requiring additional
  accounts/instructions must be constructed explicitly. Block, vote, and slot-update subscriptions are included.

## Verification

```sh
./gradlew :ethers-solana:jvmKotest :ethers-solana:macosArm64Test :ethers-providers:jvmKotest
./gradlew :ethers-solana:iosSimulatorArm64Test :ethers-solana:compileTestKotlinIosArm64 :ethers-solana:compileTestKotlinIosX64
# Android device smoke test
./gradlew :ethers-solana:connectedAndroidDeviceTest
```

Common tests include RFC8032 signing, upstream PDA/transaction fixtures, an independent Solana CLI message/signature
fixture, RPC wire shapes, and all subscription decoders. Provider tests cover numeric subscription IDs, reconnects,
cancellation, and terminal events. `JavaSignatureTest` checks that JVM signatures declare no checked exceptions.

The committed [live transaction corpus](src/commonTest/resources/transactions/README.md) adds 200 legacy and
200 v0 mainnet transactions with paired RPC JSON and binary bytes. Common tests verify signatures, exact
binary roundtrips, reconstruction from RPC fields, lossless JSON values and metadata indices. The requested
200 live v1 samples remain pending: bounded public testnet/devnet discovery found none. Constructed v1
fixtures are tested separately and are not counted toward that live corpus.

An optional local-validator test creates ephemeral test accounts and uses the local faucet. Start your own
`solana-test-validator` and opt in (loopback endpoints only):

```sh
SOLANA_VALIDATOR_HTTP=http://127.0.0.1:8899 SOLANA_VALIDATOR_WS=ws://127.0.0.1:8900 \
  ./gradlew :ethers-solana:jvmKotest --rerun-tasks
```

With a v1-enabled validator (Agave 4.2+), also set `SOLANA_VALIDATOR_V1=true` to run the v1 integration
test. It simulates and submits a transaction larger than 1232 bytes, checks its fee, and reads back its
typed inline config and recipient balance. This test requires only the loopback HTTP endpoint.
Common v1 tests independently check the exact SIMD wire layout and an Ed25519 signature generated by
Node crypto, all config masks, partial signatures, malformed inputs, and the 4096-byte envelope boundary.

See [NOTICE](NOTICE) for upstream provenance and licensing.

## More

- Generated program bindings: [ethers-solana-idl](../ethers-solana-idl/README.md) generates typed accounts, instructions,
  events, errors and constants from Anchor IDLs, run through the `ethersSolanaIdl` extension of the
  [Gradle plugin](../ethers-abigen-plugin/README.md#solana-program-bindings) or its own CLI (`io.ethers.solana.idl.SolanaIdlCliKt`).
- Transport: [ethers-rpc](../ethers-rpc/README.md) provides the HTTP/WebSocket clients, `RpcClientConfig`, `RpcRequest`,
  `RpcSubscribe` and batching this module builds on; `Result` comes from [ethers-common](../ethers-common/README.md).
- Tests as usage references: [transactions and requests](src/commonTest/kotlin/io/ethers/solana/SolanaTransactionRequestTest.kt),
  [v1](src/commonTest/kotlin/io/ethers/solana/SolanaTxV1Test.kt),
  [provider](src/commonTest/kotlin/io/ethers/solana/SolanaProviderTest.kt),
  [subscriptions](src/commonTest/kotlin/io/ethers/solana/SubscriptionsTest.kt),
  [Borsh codec](src/commonTest/kotlin/io/ethers/solana/codec/BorshCodecTest.kt),
  [program accounts](src/commonTest/kotlin/io/ethers/solana/program/SolanaAccountTest.kt),
  [events](src/commonTest/kotlin/io/ethers/solana/program/SolanaEventsTest.kt),
  [executed instructions](src/commonTest/kotlin/io/ethers/solana/program/ExecutedInstructionsTest.kt).
- Benchmarks: JMH benchmarks in [src/jmh](src/jmh), run with `./gradlew :ethers-solana:jmh`.
