# ethers-core

Core EVM data types (package `io.ethers.core.types`): addresses, hashes, blocks, logs, receipts, all transaction types,
signatures, call/state/block overrides and tracer definitions, together with their RLP encoding and JSON-RPC
(`kotlinx.serialization`) serializers. Targets JVM, Android, macOS and iOS. It is exposed transitively by
`ethers-providers`, `ethers-abi` and `ethers-signers`; depend on it directly only when you need the types alone. It
re-exports `ethers-common`, `ethers-rlp` and `ethers-crypto` as `api` dependencies.

## Features

- **Primitive types**: `Address`, `Hash`, `Bytes`, `Bloom` with hex parsing (`fromHex` returns a `Result`,
  `fromHexUnsafe` skips validation), zero-copy `asByteArray` and RLP encoding. `Bloom` supports `add` and `contains`.
- **Address utilities**: EIP-55 / EIP-1191 checksums with `Address.toChecksumString(chainId)`, contract address
  prediction with `Address.computeCreate` and `Address.computeCreate2` (takes the hash of the init code), and
  `Address.random`.
- **Transactions**: `TxLegacy`, `TxAccessList` (EIP-2930), `TxDynamicFee` (EIP-1559), `TxBlob` (EIP-4844, with
  `TxBlob.Sidecar`) and `TxSetCode` (EIP-7702), all `TransactionUnsigned` (package `io.ethers.core.types.transaction`).
  `TransactionUnsigned.signatureHash` gives the hash to sign; `TransactionSigned` recovers `from` and `hash`, checks
  `isSignatureValid`, and RLP encodes / decodes the raw EIP-2718 envelope (`toRlp`, `TransactionSigned.rlpDecode`).
  `TxType` and `ChainId` describe the type and chain.
- **EIP-7702 authorizations**: `Authorization` holds a signed authorization tuple for `TxSetCode.authorizationList`,
  with `recoverAuthority` and `verifyAuthority`. Authorizations that the chain skips decode unchanged, and
  `recoverAuthority` returns `null` if the signature or nonce is invalid. `chainIdBig` is the exact chain ID when it
  does not fit in `chainId`.
- **Signatures**: `Signature` (r, s, v) with signer recovery and verification from a hash or an EIP-191 message
  (`recoverFromHash`, `recoverFromMessage`, `verifyFromHash`, `verifyFromMessage`), 65-byte RSV conversion
  (`toByteArray`, `Signature.fromByteArray`, `Signature.fromHex`) and `recoveryId`.
- **RPC result types**: `BlockWithHashes`, `BlockWithTransactions` (both `Block`), `Withdrawal`, `RPCTransaction`,
  `TransactionReceipt`, `Log`, `FeeHistory`, `SyncStatus`, `CreateAccessList`, and the txpool types `TxpoolContent`,
  `TxpoolContentFromAddress`, `TxpoolStatus`, `TxpoolInspectResult`. Blocks, receipts and transactions keep fields
  unknown to the library (e.g. from L2 chains) in `otherFields`.
- **Call requests and block ids**: `CallRequest` (builder and DSL, `toUnsignedTransactionOrNull`), the
  `IntoCallRequest` interface implemented by every `Transaction`, and `BlockId` (`Hash`, `Number`, `Name`, with
  `BlockId.LATEST`, `SAFE`, `FINALIZED`, `PENDING`, `EARLIEST`).
- **Log filters**: `LogFilter` builder / DSL with block range or block hash (`BlockSelector`), addresses and
  `topic0`..`topic3`.
- **State, account and block overrides**: `StateOverride` (map of `AccountOverride` per address, with
  `mergeChanges`, `applyChanges`, `takeChanges`), `AccountOverride` (nonce, code, balance, state, stateDiff) and
  `BlockOverride` (number, time, gas limit, coinbase, base fee, ...; `Block.toBlockOverride`). Passed to
  `eth_call`-style methods of `Provider` in `ethers-providers`.
- **Tracers** (package `io.ethers.core.types.tracers`): `CallTracer` (with `CallFrame.flatten` and `getAllLogs`),
  `PrestateTracer` (`Result.toStateOverride`), `FourByteTracer`, `StructTracer`, `MuxTracer` (several tracers in one
  call), `NoopTracer`, `JSTracer` (custom JavaScript), and the `Tracer` interface for custom native tracers.
  `TracerConfig` adds timeout, state / block overrides and tx index; `TxTraceResult` is a per-transaction block trace
  result. Run them with `Provider.traceCall`, `traceTransaction` and `traceBlock` in `ethers-providers`.
- **Units and gas** (package `io.ethers.core.utils`): `EthUnit` converts between `WEI`, `GWEI`, `ETHER` and the other
  denominations (`toWei`, `fromWei`, `toGwei`, `toEther`, `convert`). `GasUtils.getEffectiveGasTip` /
  `getEffectiveGasPrice` compute EIP-1559 effective fees, also available on `Transaction` and `TransactionReceipt`.
- **JSON helpers** (package `io.ethers.core`): hex quantity serializers `HexLongSerializer`, `HexIntSerializer`,
  `HexBigIntegerSerializer` and the `HexBigInteger` typealias for your own `@Serializable` classes, `JsonPrimitive`
  readers (`asAddress`, `asHash`, `asBytes`, `asHexBigInteger`, `asHexLong`, ...), and `RlpDecodable.rlpDecode(Bytes)`.

### From other modules

- `FastHex`, `FastBase64`, `Result`, `Kotlinx.DEFAULT` (the shared `Json` instance) and `Hashing` (`keccak256`,
  EIP-191 `hashMessage`) live in [ethers-common](../ethers-common/README.md), although their packages are
  `io.ethers.core` / `io.ethers.crypto`. They come with this module.
- Signing a transaction (`TransactionUnsigned.sign`, `Signer.signTransaction`) is in
  [ethers-signers](../ethers-signers/README.md). Low-level secp256k1 keys are in
  [ethers-crypto](../ethers-crypto/README.md).
- There is no helper to sign an EIP-7702 `Authorization`; it must be constructed from an existing signature.
- EIP-712 typed data hashing is `EIP712TypedData` in [ethers-abi](../ethers-abi/README.md).

## Transaction types

```
Transaction
  ├── TransactionUnsigned (no Signature, RLP-encodable)
  │      ├── TxLegacy
  │      ├── TxAccessList
  │      ├── TxDynamicFee
  │      ├── TxBlob
  │      └── TxSetCode
  └── TransactionRecovered ( + "hash", "from" fields)
     ├── RPCTransaction
     └── TransactionSigned (with Signature, RLP-encodable)
```

To send a transaction, build one of the `TransactionUnsigned` implementations; signing it produces a
`TransactionSigned` that can be sent.

- `Transaction` is the base type. It holds the fields common to all transaction types, excluding the signature
  related ones (`from`, `hash`, `r`, `s`, `v`): enough to see what the transaction does, but not who sent it.
- `TransactionUnsigned` is an unsigned transaction that can be signed. Its implementations are the supported
  transaction types:
    - `TxLegacy`: pre-[EIP-2718](https://eips.ethereum.org/EIPS/eip-2718) legacy transaction.
    - `TxAccessList`: access list transaction, [EIP-2930](https://eips.ethereum.org/EIPS/eip-2930).
    - `TxDynamicFee`: dynamic fee transaction (London), [EIP-1559](https://eips.ethereum.org/EIPS/eip-1559).
    - `TxBlob`: blob transaction (Cancun), [EIP-4844](https://eips.ethereum.org/EIPS/eip-4844).
    - `TxSetCode`: set code transaction (Prague), [EIP-7702](https://eips.ethereum.org/EIPS/eip-7702).
- `TransactionRecovered` adds the recovered `from` address and the transaction `hash`.
    - `RPCTransaction` also has the `r`, `s`, `v` fields and is returned for block / RPC transactions.
    - `TransactionSigned` has a valid signature and is what gets sent.

## Implementing new types

Annotate new data types with `@Serializable` and give them a custom `KSerializer` where the wire format is not the
default one; see [Address](src/commonMain/kotlin/io/ethers/core/types/Address.kt). If a type is only received from
the node, only deserialization needs to be correct. Ethereum encodes most scalars as 0x-prefixed hex strings, so
annotate such fields with e.g. `@Serializable(with = HexLongSerializer::class)`
([HexSerializers](src/commonMain/kotlin/io/ethers/core/HexSerializers.kt)).

## 💻 Example

Build, sign, encode and decode an EIP-1559 transaction. Signing uses `PrivateKeySigner` from `ethers-signers`.

```kotlin
val signer = PrivateKeySigner("0x0123456789012345678901234567890123456789012345678901234567890123")

val unsigned = TxDynamicFee(
    to = Address("0xF0109fC8DF283027b6285cc889F5aA624EaC1F55"),
    value = EthUnit.ETHER.toWei("0.01").toBigInteger(),
    nonce = 12,
    gas = 21_000,
    gasFeeCap = EthUnit.GWEI.toWei(30).toBigInteger(),
    gasTipCap = EthUnit.GWEI.toWei(1).toBigInteger(),
    data = null,
    chainId = 1L,
    accessList = emptyList(),
)

val signed: TransactionSigned = unsigned.sign(signer)
println("tx ${signed.hash} from ${signed.from.toChecksumString()}")

// raw EIP-2718 envelope, as sent with eth_sendRawTransaction
val raw = signed.toRlp()
val decoded = TransactionSigned.rlpDecode(raw)!!
check(decoded.hash == signed.hash && decoded.from == signer.address)

// address of a contract deployed by the sender's next transaction
val contract = Address.computeCreate(signed.from, signed.nonce + 1)
```

## More

- Tracers with state and block overrides:
  [SimulateBlockTransactions.kt](../examples/src/jvmSharedMain/kotlin/io/ethers/examples/batchrequests/SimulateBlockTransactions.kt)
- Raw transaction decoding, CREATE / CREATE2 and other usages: [tests](src/commonTest/kotlin/io/ethers/core), e.g.
  [AddressTest](src/commonTest/kotlin/io/ethers/core/types/AddressTest.kt) and
  [TransactionUnsignedTest](src/commonTest/kotlin/io/ethers/core/types/transactions/TransactionUnsignedTest.kt)
- Hex, `Result` and hashing: [ethers-common](../ethers-common/README.md); keys and HD wallets:
  [ethers-crypto](../ethers-crypto/README.md); RLP: [ethers-rlp](../ethers-rlp/README.md)
