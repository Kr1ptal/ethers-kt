# ethers-common

Chain-agnostic primitives shared by the EVM and Solana modules: the `Result` type, hex / Base64 / Base58 codecs,
hashing and JSON helpers. Targets JVM, Android, macOS and iOS. You rarely depend on it directly: `ethers-core`,
`ethers-crypto`, `ethers-rpc` and `ethers-solana-idl` expose it as an `api` dependency, so every other module brings it
in.

Note on packages: the code lives in `io.ethers.core` (`Result`, `FastHex`, `FastBase64`, `Kotlinx`, serializers) and
`io.ethers.crypto` (`Hashing`, `Base58`), packages that are shared with `ethers-core` and `ethers-crypto`. If you are
looking for one of these classes in those modules, it is here.

## Features

- **Result type**: `Result` (`Result.Success` / `Result.Failure`) is returned instead of throwing by RPC calls and
  parsers across the library. Combinators `map`, `mapError`, `andThen`, `orElse`, `onSuccess`, `onFailure`; unwrapping
  with `unwrap`, `unwrapOrNull`, `unwrapElse`, `unwrapOrElse`, `unwrapError*` and `unwrapOrReturn` for early return;
  top-level `success` / `failure` constructors and `isSuccess` / `isFailure` / `isNullOrFailure`. `kotlin.Result`
  bridges: `toResult`, `andThen`, `andThenCatching`, `unwrapOrReturn`. Exported to Swift as `EthersResult`.
- **Error values**: `ThrowableError`, the interface for error values that can become exceptions (`toException`,
  `asTypeOrNull`, `ThrowableError.Exception`), and `HexDecodingError`.
- **Hex codec**: `FastHex.encodeWithPrefix` / `encodeWithoutPrefix` (bytes, `Int`, `Long`, `BigInteger`),
  `encodeAsBytes`, `decode` (with or without `0x`, odd length allowed), `decodeUnsafe` (no validation) and
  `isValidHex`.
- **Base64 codec**: `FastBase64.encode` / `decode` (standard RFC 4648 alphabet, padded).
- **Base58 codec**: `Base58.encode`, `decode`, `decodeOrNull` (Bitcoin alphabet, no checksum; package
  `io.ethers.crypto`).
- **Hashing** (package `io.ethers.crypto`): `Hashing.keccak256`, EIP-191 `personal_sign` message hash
  `Hashing.hashMessage`, `sha256`, `hmacSha512`, `sha256ripe160` (BIP-32 fingerprints), EIP-4844
  `blobVersionedHash`, and `generateRandomBytes` (secure random).
- **JSON**: `Kotlinx.DEFAULT`, the shared `Json` instance (ignores unknown keys, lenient), and serializers for JSON
  numbers: `NumericBigInteger` / `NumericBigDecimal` typealiases with `BigIntegerNumberSerializer` /
  `BigDecimalNumberSerializer`. Hex-quantity serializers are in `ethers-core`.

Not here: secp256k1 signing and key recovery, BIP-32 and BIP-39 are in [ethers-crypto](../ethers-crypto/README.md);
EIP-712 typed data hashing is `EIP712TypedData.signatureHash` in [ethers-abi](../ethers-abi/README.md).

## 💻 Example

```kotlin
val bytes = "ethers-common".encodeToByteArray()

val hex = FastHex.encodeWithPrefix(bytes) // "0x6574686572732d636f6d6d6f6e"
val decoded = FastHex.decode(hex) // also accepts input without "0x"

val dataHash = Hashing.keccak256(bytes)
val messageHash = Hashing.hashMessage(bytes) // EIP-191: keccak256("\x19Ethereum Signed Message:\n" + len + message)

fun parseHex(input: String): Result<ByteArray, String> {
    return if (FastHex.isValidHex(input)) success(FastHex.decode(input)) else failure("invalid hex: $input")
}

val size = parseHex(hex).map { it.size }.unwrap() // 13
val empty = parseHex("0xzz").unwrapElse(ByteArray(0))
parseHex("0xzz").onFailure { println(it) }
```

## More

- Tests: [io.ethers.core](src/commonTest/kotlin/io/ethers/core) (`Result`, `FastHex`, `FastBase64`, serializers) and
  [io.ethers.crypto](src/commonTest/kotlin/io/ethers/crypto) (`Hashing`, `Base58`)
- EVM types built on these primitives: [ethers-core](../ethers-core/README.md)
