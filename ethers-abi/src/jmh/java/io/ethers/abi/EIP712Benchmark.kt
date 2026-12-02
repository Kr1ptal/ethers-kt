package io.ethers.abi

import io.ethers.abi.eip712.EIP712Codec
import io.ethers.abi.eip712.EIP712Domain
import io.ethers.abi.eip712.EIP712TypedData
import io.ethers.core.Kotlinx
import io.ethers.core.types.Address
import io.ethers.core.types.Bytes
import io.github.artificialpb.bignum.BigInteger
import org.openjdk.jmh.annotations.Benchmark
import org.openjdk.jmh.annotations.BenchmarkMode
import org.openjdk.jmh.annotations.Fork
import org.openjdk.jmh.annotations.Measurement
import org.openjdk.jmh.annotations.Mode
import org.openjdk.jmh.annotations.OutputTimeUnit
import org.openjdk.jmh.annotations.Warmup
import org.openjdk.jmh.profile.GCProfiler
import org.openjdk.jmh.runner.Runner
import org.openjdk.jmh.runner.options.OptionsBuilder
import java.util.concurrent.TimeUnit

/**
 * EIP-712 hashing benchmarks, using a Seaport `OrderComponents` order: nested struct arrays and many
 * address/uint256/bytes32 fields.
 * */
@Fork(value = 1)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 3, time = 2)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
open class EIP712Benchmark {
    /** Struct hash of a typed struct, the codec path that bypasses [EIP712TypedData]. */
    @Benchmark
    fun hashStructFromStruct(): ByteArray {
        return EIP712Codec.hashStruct(ORDER)
    }

    /** Struct hash of map-based typed data, e.g. deserialized from `eth_signTypedData_v4` JSON. */
    @Benchmark
    fun hashStructFromTypedData(): ByteArray {
        return EIP712Codec.hashStruct(JSON_TYPED_DATA)
    }

    /** Converting a typed struct into [EIP712TypedData]. */
    @Benchmark
    fun typedDataFromStruct(): EIP712TypedData {
        return EIP712TypedData.from(ORDER, DOMAIN)
    }

    /** The common signing flow: typed struct -> [EIP712TypedData] -> signature hash, with a reused domain. */
    @Benchmark
    fun signatureHashFromStruct(): ByteArray {
        return EIP712TypedData.from(ORDER, DOMAIN).signatureHash()
    }

    /** Signature hash of map-based typed data, e.g. deserialized from JSON (domain separator already cached). */
    @Benchmark
    fun signatureHashFromTypedData(): ByteArray {
        return JSON_TYPED_DATA.signatureHash()
    }

    /** Constructing a domain and computing its separator. */
    @Benchmark
    fun domainSeparator(): ByteArray {
        return EIP712Domain(DOMAIN_NAME, DOMAIN_VERSION, DOMAIN_CHAIN_ID, DOMAIN_CONTRACT).separator
    }

    /** Decoding `eth_signTypedData_v4` JSON and computing its signature hash. */
    @Benchmark
    fun signatureHashFromJson(): ByteArray {
        return Kotlinx.DEFAULT.decodeFromString(EIP712TypedData.serializer(), TYPED_DATA_JSON).signatureHash()
    }

    data class OfferItem(
        val itemType: BigInteger,
        val token: Address,
        val identifierOrCriteria: BigInteger,
        val startAmount: BigInteger,
        val endAmount: BigInteger,
    ) : ContractStruct {
        override val tuple: List<Any> = listOf(itemType, token, identifierOrCriteria, startAmount, endAmount)
        override val abiType: AbiType.Struct<*>
            get() = abi

        companion object : StructFactory<OfferItem> {
            override val abi: AbiType.Struct<OfferItem> = AbiType.Struct(
                OfferItem::class,
                ::fromTuple,
                AbiType.Struct.Field("itemType", AbiType.UInt(8)),
                AbiType.Struct.Field("token", AbiType.Address),
                AbiType.Struct.Field("identifierOrCriteria", AbiType.UInt(256)),
                AbiType.Struct.Field("startAmount", AbiType.UInt(256)),
                AbiType.Struct.Field("endAmount", AbiType.UInt(256)),
            )

            override fun fromTuple(data: List<Any>): OfferItem = OfferItem(
                data[0] as BigInteger,
                data[1] as Address,
                data[2] as BigInteger,
                data[3] as BigInteger,
                data[4] as BigInteger,
            )
        }
    }

    data class ConsiderationItem(
        val itemType: BigInteger,
        val token: Address,
        val identifierOrCriteria: BigInteger,
        val startAmount: BigInteger,
        val endAmount: BigInteger,
        val recipient: Address,
    ) : ContractStruct {
        override val tuple: List<Any> =
            listOf(itemType, token, identifierOrCriteria, startAmount, endAmount, recipient)
        override val abiType: AbiType.Struct<*>
            get() = abi

        companion object : StructFactory<ConsiderationItem> {
            override val abi: AbiType.Struct<ConsiderationItem> = AbiType.Struct(
                ConsiderationItem::class,
                ::fromTuple,
                AbiType.Struct.Field("itemType", AbiType.UInt(8)),
                AbiType.Struct.Field("token", AbiType.Address),
                AbiType.Struct.Field("identifierOrCriteria", AbiType.UInt(256)),
                AbiType.Struct.Field("startAmount", AbiType.UInt(256)),
                AbiType.Struct.Field("endAmount", AbiType.UInt(256)),
                AbiType.Struct.Field("recipient", AbiType.Address),
            )

            override fun fromTuple(data: List<Any>): ConsiderationItem = ConsiderationItem(
                data[0] as BigInteger,
                data[1] as Address,
                data[2] as BigInteger,
                data[3] as BigInteger,
                data[4] as BigInteger,
                data[5] as Address,
            )
        }
    }

    data class OrderComponents(
        val offerer: Address,
        val zone: Address,
        val offer: List<OfferItem>,
        val consideration: List<ConsiderationItem>,
        val orderType: BigInteger,
        val startTime: BigInteger,
        val endTime: BigInteger,
        val zoneHash: Bytes,
        val salt: BigInteger,
        val conduitKey: Bytes,
        val counter: BigInteger,
    ) : ContractStruct {
        override val tuple: List<Any> = listOf(
            offerer,
            zone,
            offer,
            consideration,
            orderType,
            startTime,
            endTime,
            zoneHash,
            salt,
            conduitKey,
            counter,
        )
        override val abiType: AbiType.Struct<*>
            get() = abi

        companion object : StructFactory<OrderComponents> {
            override val abi: AbiType.Struct<OrderComponents> = AbiType.Struct(
                OrderComponents::class,
                ::fromTuple,
                AbiType.Struct.Field("offerer", AbiType.Address),
                AbiType.Struct.Field("zone", AbiType.Address),
                AbiType.Struct.Field("offer", AbiType.Array(OfferItem)),
                AbiType.Struct.Field("consideration", AbiType.Array(ConsiderationItem)),
                AbiType.Struct.Field("orderType", AbiType.UInt(8)),
                AbiType.Struct.Field("startTime", AbiType.UInt(256)),
                AbiType.Struct.Field("endTime", AbiType.UInt(256)),
                AbiType.Struct.Field("zoneHash", AbiType.FixedBytes(32)),
                AbiType.Struct.Field("salt", AbiType.UInt(256)),
                AbiType.Struct.Field("conduitKey", AbiType.FixedBytes(32)),
                AbiType.Struct.Field("counter", AbiType.UInt(256)),
            )

            @Suppress("UNCHECKED_CAST")
            override fun fromTuple(data: List<Any>): OrderComponents = OrderComponents(
                data[0] as Address,
                data[1] as Address,
                data[2] as List<OfferItem>,
                data[3] as List<ConsiderationItem>,
                data[4] as BigInteger,
                data[5] as BigInteger,
                data[6] as BigInteger,
                data[7] as Bytes,
                data[8] as BigInteger,
                data[9] as Bytes,
                data[10] as BigInteger,
            )
        }
    }

    companion object {
        private const val DOMAIN_NAME = "Seaport"
        private const val DOMAIN_VERSION = "1.6"
        private val DOMAIN_CHAIN_ID = BigInteger.ONE
        private val DOMAIN_CONTRACT = Address("0x0000000000000068F116a894984e2DB1123eB395")
        private val DOMAIN = EIP712Domain(DOMAIN_NAME, DOMAIN_VERSION, DOMAIN_CHAIN_ID, DOMAIN_CONTRACT)

        private val ORDER = OrderComponents(
            offerer = Address("0x6225Dd7302a5aA91116A057a03722A2B12b87337"),
            zone = Address("0x004C00500000aD104D7DBd00e3ae0A5C00560C00"),
            offer = listOf(
                OfferItem(
                    itemType = BigInteger.TWO,
                    token = Address("0xA604060890923Ff400e8c6f5290461A83AEDACec"),
                    identifierOrCriteria = BigInteger("2"),
                    startAmount = BigInteger("1000000000000000000"),
                    endAmount = BigInteger("3000000000000000000"),
                ),
            ),
            consideration = listOf(
                ConsiderationItem(
                    itemType = BigInteger.ONE,
                    token = Address("0xC02aaA39b223FE8D0A0e5C4F27eAD9083C756Cc2"),
                    identifierOrCriteria = BigInteger.ONE,
                    startAmount = BigInteger("100000000000"),
                    endAmount = BigInteger("300000000000"),
                    recipient = Address("0x6225Dd7302a5aA91116A057a03722A2B12b87337"),
                ),
                ConsiderationItem(
                    itemType = BigInteger.ONE,
                    token = Address("0xC02aaA39b223FE8D0A0e5C4F27eAD9083C756Cc2"),
                    identifierOrCriteria = BigInteger.ZERO,
                    startAmount = BigInteger("2500000000"),
                    endAmount = BigInteger("7500000000"),
                    recipient = Address("0x0000a26b00c1F0DF003000390027140000fAa719"),
                ),
            ),
            orderType = BigInteger.ZERO,
            startTime = BigInteger("1757856850"),
            endTime = BigInteger("2757856850"),
            zoneHash = Bytes("0x0000000000000000000000000000000000000000000000000000000000000000"),
            salt = BigInteger("16178208897136618"),
            conduitKey = Bytes("0x0000007b02230091a7ed01230072f7006a004d60a8d4e71d599b8104250f0000"),
            counter = BigInteger.ZERO,
        )

        private val TYPED_DATA_JSON = Kotlinx.DEFAULT.encodeToString(
            EIP712TypedData.serializer(),
            EIP712TypedData.from(ORDER, DOMAIN),
        )

        // decoded from JSON, so it only has the map-based message
        private val JSON_TYPED_DATA = Kotlinx.DEFAULT.decodeFromString(EIP712TypedData.serializer(), TYPED_DATA_JSON)

        @JvmStatic
        fun main(args: Array<String>) {
            val options = OptionsBuilder()
                .include(EIP712Benchmark::class.java.simpleName)
                .addProfiler(GCProfiler::class.java)
                .build()

            Runner(options).run()
        }
    }
}
