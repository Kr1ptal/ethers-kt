# ethers-signers

Signing of transactions, [EIP-191](https://eips.ethereum.org/EIPS/eip-191) messages and raw hashes behind a single
`Signer` interface (package `io.ethers.signers`), with private key and BIP-39 mnemonic key sources. Available on every
target; add it as a direct dependency (it brings `ethers-core` and `ethers-crypto` with it).

## Features

- **`Signer` interface**: the common abstraction used by contract bindings and providers to send transactions. Other
  key sources are added by implementing `Signer`, whose only required member is `signHash`.
- **Transaction signing**: `Signer.signTransaction` (or `TransactionUnsigned.sign(signer)`) turns a
  `TransactionUnsigned` of any type into a `TransactionSigned`, applying EIP-155 replay protection to legacy
  transactions that have a chain id.
- **Message signing (EIP-191, `personal_sign`)**: `Signer.signMessage` prefixes and hashes the message with
  `Hashing.hashMessage` (ethers-common, package `io.ethers.crypto`) and signs it.
- **Raw hash signing**: `Signer.signHash` signs a 32-byte hash as-is, without any prefix.
- **Non-throwing variants**: `trySignTransaction`, `trySignMessage` and `trySignHash` return
  `Result<_, Signer.SigningError>` instead of throwing.
- **Private key signer**: `PrivateKeySigner` from a hex string, `Bytes`, `ByteArray` or `Secp256k1.SigningKey`;
  `PrivateKeySigner.random()` creates a new random key.
- **Mnemonic key source (BIP-39 / BIP-32)**: `MnemonicKeySource` derives `PrivateKeySigner`s from a mnemonic
  (`String`, word list or `MnemonicCode`), an optional passphrase and an `HDPath` (default `HDPath.ETHEREUM`,
  `m/44'/60'/0'/0`); `getAccount(index)` returns the signer for an account index. `MnemonicCode` and `HDPath` live in
  ethers-crypto.
- **EIP-712 typed data signing (in ethers-abi)**: `Signer.signTypedData(typedData)` and `EIP712TypedData.sign(signer)`
  are defined in the `ethers-abi` module, package `io.ethers.abi.eip712`, because typed data is built from ABI types.
  So is `Signer.signERC7739` (`ERC7739.sign`), which signs as the owner of an ERC-7739 smart account. See the
  [ethers-abi README](../ethers-abi/README.md).
- **Signature recovery (in ethers-core)**: `Signature.recoverFromMessage` and `Signature.recoverFromHash` return the
  signer's `Address`.
- **Google Cloud KMS signer (in ethers-signers-gcp)**: `GcpSigner`, see the
  [ethers-signers-gcp README](../ethers-signers-gcp/README.md).

## 💻 Example

```kotlin
val signer = PrivateKeySigner("0x1234567890abcdef1234567890abcdef1234567890abcdef1234567890abcdef")
// or derive one from a mnemonic: MnemonicKeySource("<12 or 24 words>").getAccount(0)

// sign a message (EIP-191) and recover the signer address
val message = "ethers-signers".encodeToByteArray()
val signature = signer.signMessage(message)
val recoveredAddress = signature.recoverFromMessage(message)

// sign a transaction
val tx = TxDynamicFee(
    to = Address("0x1be31a94361a391bbafb2a4ccd704f57dc04d4bb"),
    value = "1000000000".toBigInteger(),
    nonce = 12425132,
    gas = 2000000,
    gasFeeCap = "210000000000".toBigInteger(),
    gasTipCap = "21000000000".toBigInteger(),
    data = Bytes("0x1214abcdef12445980"),
    chainId = 1L,
    accessList = emptyList(),
)
val signedTx = signer.signTransaction(tx)
```

## More

- EIP-712 signing examples:
  [EIP712CustomStructSigning.kt](../examples/src/jvmSharedMain/kotlin/io/ethers/examples/eip712/EIP712CustomStructSigning.kt)
  (hand-written struct, offline) and
  [EIP712SeaportOrderSigning.kt](../examples/src/jvmSharedMain/kotlin/io/ethers/examples/eip712/EIP712SeaportOrderSigning.kt)
  (abigen-generated struct).
- Sending a signed contract transaction:
  [TransferERC20.kt](../examples/src/jvmSharedMain/kotlin/io/ethers/examples/abi/TransferERC20.kt).
- Tests: [PrivateKeySignerTest.kt](src/commonTest/kotlin/io/ethers/signers/PrivateKeySignerTest.kt),
  [MnemonicKeySourceTest.kt](src/commonTest/kotlin/io/ethers/signers/MnemonicKeySourceTest.kt).
- Related: [ethers-abi](../ethers-abi/README.md) (EIP-712), [ethers-core](../ethers-core/README.md) (`Signature`,
  transaction types), [ethers-crypto](../ethers-crypto/README.md) (`Secp256k1`, `MnemonicCode`, `HDPath`),
  [all examples](../examples/README.md).
