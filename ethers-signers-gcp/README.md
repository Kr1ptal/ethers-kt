# ethers-signers-gcp

A `Signer` backed by a secp256k1 key held in [Google Cloud KMS](https://cloud.google.com/kms), so the private key never
leaves GCP. JVM and Android only (no Apple targets), since it wraps the Google Cloud KMS Java client. Add it as a direct
dependency; it brings in `ethers-signers` (package `io.ethers.signers`).

## Features

- **KMS-backed signer**: `GcpSigner` implements `Signer`, so it signs transactions, EIP-191 messages, raw hashes and
  EIP-712 typed data (`Signer.signTypedData` in ethers-abi) like any other signer. Each `signHash` is a KMS
  `asymmetricSign` call; the recovery id is derived locally by recovering against the signer's address.
- **Address lookup**: `GcpSigner.create(client, keyName)` (also with a key name string, or project / location / key
  ring / key / version ids) fetches the key's public key from KMS, checks that it is an `EC_SIGN_SECP256K1_SHA256` key
  and resolves the address. It returns `Result<GcpSigner, GcpSigner.AddressFetchError>` instead of throwing.
- **Known address**: the `GcpSigner` constructors take a `KeyManagementServiceClient`, the key (`CryptoKeyVersionName`,
  its string form, or the individual ids) and the `Address`, and make no call to GCP.

## 💻 Example

```kotlin
// create a client - can be reused for multiple signers
val client = KeyManagementServiceClient.create()

// define the key name
val keyName = CryptoKeyVersionName.of("my-project", "global", "my-keyring", "my-key", "1")

// create a signer by automatically resolving the address by doing an external call to GCP
val signer = GcpSigner.create(client, keyName).unwrap()
val signature = signer.signHash(ByteArray(32))
val signedTx = signer.signTransaction(tx) // tx: any TransactionUnsigned
```

## More

- [ethers-signers README](../ethers-signers/README.md): the `Signer` interface and what can be signed.
- Tests: [GcpSignerTest.kt](src/jvmSharedTest/kotlin/io/ethers/signers/GcpSignerTest.kt).
