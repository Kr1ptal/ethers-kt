package io.ethers.abi.eip712

import io.ethers.abi.AbiType
import io.ethers.abi.ContractStruct
import io.ethers.core.FastHex
import io.ethers.core.getOrNull
import io.ethers.core.types.Address
import io.ethers.core.types.Bytes
import io.ethers.core.types.Hash
import io.github.artificialpb.bignum.BigInteger
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable(with = EIP712DomainSerializer::class)
data class EIP712Domain(
    val name: String? = null,
    val version: String? = null,
    val chainId: BigInteger? = null,
    val verifyingContract: Address? = null,
    val salt: Bytes? = null,
) : ContractStruct {
    override val tuple: List<Any> = buildList {
        name?.let { add(it) }
        version?.let { add(it) }
        chainId?.let { add(it) }
        verifyingContract?.let { add(it) }
        salt?.let { add(it) }
    }

    // Racy single-check cache, like String.hashCode: a plain field, so reads carry no synchronization cost. A race at
    // worst computes the same hash twice. Hash keeps its bytes in a final field, which guarantees the array contents
    // are visible to any thread that sees the reference.
    private var separatorCache: Hash? = null

    /**
     * The EIP-712 domain separator, `hashStruct(domain)`. Computed on first access and cached.
     * */
    val separator: ByteArray
        get() {
            val cached = separatorCache
            if (cached != null) return cached.asByteArray()

            val hash = Hash(EIP712Codec.hashStruct(this))
            separatorCache = hash
            return hash.asByteArray()
        }

    /**
     * The struct type, shared by all domains with the same fields present, so its EIP-712 type hash and type map are
     * computed once rather than per domain instance.
     * */
    override val abiType: AbiType.Struct<EIP712Domain> = structType(
        (if (name != null) FLAG_NAME else 0) or
            (if (version != null) FLAG_VERSION else 0) or
            (if (chainId != null) FLAG_CHAIN_ID else 0) or
            (if (verifyingContract != null) FLAG_VERIFYING_CONTRACT else 0) or
            (if (salt != null) FLAG_SALT else 0),
    )

    companion object {
        private const val FLAG_NAME = 1
        private const val FLAG_VERSION = 1 shl 1
        private const val FLAG_CHAIN_ID = 1 shl 2
        private const val FLAG_VERIFYING_CONTRACT = 1 shl 3
        private const val FLAG_SALT = 1 shl 4

        // One lazily created struct type per combination of present fields. Racy single-check per slot: a race at
        // worst creates two equal struct types. AbiType.Struct is safely published, since its fields are final and its
        // caches are race-safe themselves.
        private val STRUCT_TYPES = arrayOfNulls<AbiType.Struct<EIP712Domain>>(1 shl 5)

        private fun structType(flags: Int): AbiType.Struct<EIP712Domain> {
            val cached = STRUCT_TYPES[flags]
            if (cached != null) return cached

            val type = createStructType(flags)
            STRUCT_TYPES[flags] = type
            return type
        }

        private fun createStructType(flags: Int) = AbiType.Struct(
            EIP712Domain::class,
            { data: List<Any> ->
                var index = 0
                EIP712Domain(
                    name = if (flags and FLAG_NAME != 0) data[index++] as String else null,
                    version = if (flags and FLAG_VERSION != 0) data[index++] as String else null,
                    chainId = if (flags and FLAG_CHAIN_ID != 0) data[index++] as BigInteger else null,
                    verifyingContract = if (flags and FLAG_VERIFYING_CONTRACT != 0) data[index++] as Address else null,
                    salt = if (flags and FLAG_SALT != 0) data[index++] as Bytes else null,
                )
            },
            buildList {
                if (flags and FLAG_NAME != 0) add(AbiType.Struct.Field("name", AbiType.String))
                if (flags and FLAG_VERSION != 0) add(AbiType.Struct.Field("version", AbiType.String))
                if (flags and FLAG_CHAIN_ID != 0) add(AbiType.Struct.Field("chainId", AbiType.UInt(256)))
                if (flags and FLAG_VERIFYING_CONTRACT != 0) {
                    add(AbiType.Struct.Field("verifyingContract", AbiType.Address))
                }
                if (flags and FLAG_SALT != 0) add(AbiType.Struct.Field("salt", AbiType.FixedBytes(32)))
            },
        )
    }
}

internal object EIP712DomainSerializer : KSerializer<EIP712Domain> {
    override val descriptor = buildClassSerialDescriptor("EIP712Domain")

    override fun serialize(encoder: Encoder, value: EIP712Domain) {
        val jsonEncoder = encoder as JsonEncoder
        jsonEncoder.encodeJsonElement(
            buildJsonObject {
                value.name?.let { put("name", JsonPrimitive(it)) }
                value.version?.let { put("version", JsonPrimitive(it)) }
                value.chainId?.let { put("chainId", JsonPrimitive(it.toString())) }
                value.verifyingContract?.let { put("verifyingContract", JsonPrimitive(it.toString())) }
                value.salt?.let { put("salt", JsonPrimitive(FastHex.encodeWithPrefix(it.asByteArray()))) }
            },
        )
    }

    override fun deserialize(decoder: Decoder): EIP712Domain {
        val jsonDecoder = decoder as JsonDecoder
        val obj = jsonDecoder.decodeJsonElement().jsonObject

        val name: String? = obj.getOrNull("name") { jsonPrimitive.content }
        val version: String? = obj.getOrNull("version") { jsonPrimitive.content }
        val chainId: BigInteger? = obj.getOrNull("chainId") { BigInteger(jsonPrimitive.content) }
        val verifyingContract: Address? = obj.getOrNull("verifyingContract") { Address(jsonPrimitive.content) }
        val salt: Bytes? = obj.getOrNull("salt") { Bytes(jsonPrimitive.content) }

        return EIP712Domain(
            name = name,
            version = version,
            chainId = chainId,
            verifyingContract = verifyingContract,
            salt = salt,
        )
    }
}
