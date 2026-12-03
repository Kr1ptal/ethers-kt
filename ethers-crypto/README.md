# ethers-crypto

ECDSA signing and public key recovery on the **secp256k1** curve (backed by ACINQ's `secp256k1-kmp`, native JNI on JVM
and Android), plus BIP-32 HD key derivation and BIP-39 mnemonic codes. Targets JVM, Android, macOS and iOS. It is
exposed transitively by `ethers-core` and `ethers-signers`; most code uses it through `PrivateKeySigner` and
`MnemonicKeySource` in `ethers-signers` rather than directly.

## Features

- **secp256k1 keys and signing**: `Secp256k1.SigningKey` (from a 32-byte private key or `BigInteger`) exposes
  `publicKey`, `publicKeyCompressed` and `signHash`, which returns an `ECDSASignature` (r, s, recovery id v) with a
  low-s value.
- **Public key recovery and addresses**: `Secp256k1.recoverPublicKey` recovers the public key from a hash and r, s,
  recovery id; `Secp256k1.publicKeyToAddress` derives the 20-byte Ethereum address. `Secp256k1.privateKeyAdd` adds a
  tweak to a private key.
- **BIP-32 HD keys** (package `io.ethers.crypto.bip32`): `ExtendedSigningKey.fromSeed`, `derivePath`, `deriveChild`,
  `fingerprint`; derivation paths with `HDPath.parse`, `HDPath.ETHEREUM` (`m/44'/60'/0'/0`), `extend` and
  `indexAtDepth`.
- **BIP-39 mnemonics** (package `io.ethers.crypto.bip39`): `MnemonicCode` from words or a phrase,
  `MnemonicCode.fromRandomEntropy`, `fromEntropy`, `getSeed(passphrase)`, `getEntropy`, with checksum validation.
  Word lists implement `MnemonicWordList`; `MnemonicWordListEnglish` is included.

### From other modules

- `Hashing` (`keccak256`, EIP-191 `hashMessage`, `sha256`, `hmacSha512`, ...) and `Base58` are in package
  `io.ethers.crypto` but live in [ethers-common](../ethers-common/README.md), which this module exposes.
- Account-level signing (transactions, EIP-191 messages, EIP-712 typed data) and mnemonic wallets
  (`MnemonicKeySource`) are in [ethers-signers](../ethers-signers/README.md); EIP-712 hashing is in
  [ethers-abi](../ethers-abi/README.md).
- Signature recovery to an `Address` (`Signature.recoverFromHash`, `recoverFromMessage`) is in
  [ethers-core](../ethers-core/README.md).

## 💻 Example

```kotlin
val signingKey = Secp256k1.SigningKey(
    BigInteger("1234567890abcdef1234567890abcdef1234567890abcdef1234567890abcdef", 16),
)
val address = Secp256k1.publicKeyToAddress(signingKey.publicKey)

val messageHash = Hashing.hashMessage("ethers-crypto".encodeToByteArray())
val signature = signingKey.signHash(messageHash)

val recoveredPublicKey = Secp256k1.recoverPublicKey(messageHash, signature.r, signature.s, signature.v)
check(recoveredPublicKey.contentEquals(signingKey.publicKey))

// HD wallet: BIP-39 mnemonic -> seed -> BIP-32 key at m/44'/60'/0'/0/0
val mnemonic = MnemonicCode.fromRandomEntropy(bitsOfEntropy = 128)
val account = ExtendedSigningKey.fromSeed(mnemonic.getSeed())
    .derivePath(HDPath.ETHEREUM.extend(0))
val accountAddress = Secp256k1.publicKeyToAddress(account.signingKey.publicKey)
```

## More

- Tests: [Secp256k1Test](src/commonTest/kotlin/io/ethers/crypto/Secp256k1Test.kt),
  [bip32](src/commonTest/kotlin/io/ethers/crypto/bip32), [bip39](src/commonTest/kotlin/io/ethers/crypto/bip39)
- Signers built on these keys: [ethers-signers](../ethers-signers/README.md)
