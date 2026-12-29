# ethers-rlp

Encoding and decoding of [RLP (Recursive Length Prefix)](https://ethereum.org/en/developers/docs/data-structures-and-encoding/rlp/),
the serialization format used for Ethereum transactions and other execution-layer data. The code minimizes
allocations and copying. Targets JVM, Android, macOS and iOS. It is exposed transitively by `ethers-core`, whose
types (`Address`, `Hash`, transactions, ...) implement the interfaces below; depend on it directly only for RLP alone.

## Features

- **Encoder**: `RlpEncoder` encodes `Long`, `ULong`, `BigInteger`, `ByteArray` and any `RlpEncodable` with `encode`,
  nested lists with `encodeList` (DSL block, or a `List<RlpEncodable>`) or `startList` / `finishList`, and raw bytes with
  `appendRaw`. Pass an exact size (`RlpEncoder(size, isExactSize = true)`) to avoid buffer growth.
- **Size calculation**: `RlpEncoder.sizeOf`, `sizeOfList`, `sizeOfListBody`, `lengthOfSizeInBytes` compute encoded
  sizes without encoding, used to pre-size buffers and list headers.
- **Decoder**: `RlpDecoder` decodes `decodeLong`, `decodeULong`, `decodeBigInteger`, `decodeByteArray` and nested data
  with `decodeListOrNull`, `decodeAsListOrNull` and `decodeOrNull(RlpDecodable)`. Each has a non-throwing variant
  (`...OrNull`, `decodeLongOrMinusOne`, `decodeLongOrElse`, `decodeULongOrElse`, `decodeOptionalOrElse`) that
  records `error` instead of throwing `RlpDecoderException`. Also `peekByte`, `readByte`, `isNextElementList`,
  `position`, `isDone`.
- **Custom types**: implement `RlpEncodable` (`rlpEncode`, `rlpSize`, `toRlp`) on the type and `RlpDecodable`
  (`rlpDecode(RlpDecoder)`, `rlpDecode(ByteArray)`) on its companion object. `RlpListAction` and
  `RlpDecoder.Supplier` are the Java-friendly list callbacks.

## 💻 Example

Implement the encodable interface on the type and the decodable interface on its companion object:

```kotlin
data class MyData(val a: BigInteger, val b: Long) : RlpEncodable {
    override fun rlpEncode(rlp: RlpEncoder) {
        rlp.encodeList(RlpEncoder.sizeOf(a) + RlpEncoder.sizeOf(b)) {
            encode(a)
            encode(b)
        }
    }

    override fun rlpSize(): Int = with(RlpEncoder) { sizeOfList(sizeOf(a) + sizeOf(b)) }

    companion object : RlpDecodable<MyData> {
        override fun rlpDecode(rlp: RlpDecoder): MyData? {
            return rlp.decodeListOrNull {
                MyData(
                    // returns null on error instead of throwing
                    decodeBigIntegerOrNull() ?: return null,
                    // inline variant avoids boxing the Long, unlike decodeLongOrNull
                    decodeLongOrElse { return null },
                )
            }
        }
    }
}

val encoded = MyData(bigIntegerOf(1_000_000), 42).toRlp()
val decoded = MyData.rlpDecode(encoded)
```

## More

- Tests: [RlpEncoderTest](src/commonTest/kotlin/io/ethers/rlp/RlpEncoderTest.kt),
  [RlpDecoderTest](src/commonTest/kotlin/io/ethers/rlp/RlpDecoderTest.kt)
- Real implementations: `AccessList.Item` and the transaction types in [ethers-core](../ethers-core/README.md)
