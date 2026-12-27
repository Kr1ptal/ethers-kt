package io.ethers.core.types

import io.ethers.core.FastHex
import io.ethers.core.HexBigInteger
import io.ethers.core.HexBigIntegerSerializer
import io.ethers.core.HexLongSerializer
import io.ethers.core.types.transaction.ChainId
import io.ethers.crypto.Hashing
import io.ethers.crypto.Secp256k1
import io.ethers.rlp.RlpDecodable
import io.ethers.rlp.RlpDecoder
import io.ethers.rlp.RlpEncodable
import io.ethers.rlp.RlpEncoder
import io.github.artificialpb.bignum.BigInteger
import io.github.artificialpb.bignum.bigIntegerOf
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlin.jvm.JvmStatic

/**
 * EIP-7702 Authorization structure for SetCode transactions.
 * Each authorization allows a specific address to execute code on behalf of the authority.
 *
 * Any value within the bounds of EIP-7702 is accepted: [chainIdBig], [r] and [s] below `2^256`, [nonce] below `2^64` and
 * [yParity] below `2^8`. An authorization within these bounds can still be invalid, in which case the chain skips it
 * without invalidating the transaction. [recoverAuthority] returns `null` if its signature or nonce is invalid.
 *
 * @property chainId the chain ID, `0` if valid on any chain, or [ChainId.NONE] if it does not fit in a [Long]. See
 * [chainIdBig] for the exact value.
 * @property nonce the nonce of the authority, as an unsigned 64-bit integer: values from `2^63` are negative. Use
 * [Long.toULong] to get the unsigned value.
 */
@Serializable(with = AuthorizationSerializer::class)
class Authorization private constructor(
    val chainId: Long,
    // set only if the chain ID does not fit in `chainId`, so that the common case does not allocate
    private val largeChainId: BigInteger?,
    val address: Address,
    val nonce: Long,
    val yParity: Long,
    val r: BigInteger,
    val s: BigInteger,
) : RlpEncodable {
    init {
        if (largeChainId == null) {
            require(chainId >= 0L) { "chainId must be 0 or positive" }
        } else {
            require(isUInt256(largeChainId)) { "chainId must be an unsigned 256-bit integer" }
        }
        require(yParity in 0L..0xffL) { "yParity must be an unsigned 8-bit integer" }
        require(isUInt256(r)) { "r must be an unsigned 256-bit integer" }
        require(isUInt256(s)) { "s must be an unsigned 256-bit integer" }
    }

    constructor(
        chainId: Long,
        address: Address,
        nonce: Long,
        yParity: Long,
        r: BigInteger,
        s: BigInteger,
    ) : this(chainId, null, address, nonce, yParity, r, s)

    /**
     * Create an authorization with a chain ID that may not fit in a [Long].
     */
    constructor(
        chainIdBig: BigInteger,
        address: Address,
        nonce: Long,
        yParity: Long,
        r: BigInteger,
        s: BigInteger,
    ) : this(
        if (chainIdBig.bitLength() < Long.SIZE_BITS) chainIdBig.toLong() else ChainId.NONE,
        if (chainIdBig.bitLength() < Long.SIZE_BITS) null else chainIdBig,
        address,
        nonce,
        yParity,
        r,
        s,
    )

    /**
     * The exact chain ID, also when it does not fit in [chainId].
     */
    val chainIdBig: BigInteger
        get() = largeChainId ?: bigIntegerOf(chainId)

    /**
     * Recover the authority address from this authorization signature.
     *
     * The chain ID and the state of the authority are not checked, since they depend on the chain.
     *
     * @return the recovered authority address, or null if no chain accepts this authorization: its signature is invalid
     * ([yParity] above 1, [s] above half of the curve order, or failed recovery), or its [nonce] is `2^64 - 1`
     */
    fun recoverAuthority(): Address? {
        if (nonce == MAX_NONCE || yParity > 1L || s > SECP256K1N_HALF) return null

        val message = getSignatureHash()
        val publicKey = Secp256k1.recoverPublicKey(message, r, s, yParity) ?: return null
        return Address(Secp256k1.publicKeyToAddress(publicKey))
    }

    /**
     * Verify that this authorization was signed by the given authority address.
     *
     * @param authority the expected authority address
     * @return true if the signature is valid for the given authority
     */
    fun verifyAuthority(authority: Address): Boolean {
        return recoverAuthority() == authority
    }

    /**
     * Get the hash that was signed for this authorization according to EIP-7702.
     *
     * @return the keccak256 hash of MAGIC || rlp([chain_id, address, nonce])
     */
    private fun getSignatureHash(): ByteArray {
        val bodySize = unsignedBodySize()
        val rlp = RlpEncoder(MAGIC.size + RlpEncoder.sizeOfList(bodySize), isExactSize = true)
        rlp.appendRaw(MAGIC[0])
        rlp.encodeList(bodySize) { encodeUnsignedBody(this) }

        return Hashing.keccak256(rlp.toByteArray())
    }

    override fun rlpEncode(rlp: RlpEncoder) {
        rlp.encodeList(rlpListBodySize()) {
            encodeUnsignedBody(this)
            encode(yParity)
            encode(r)
            encode(s)
        }
    }

    private fun encodeUnsignedBody(rlp: RlpEncoder) {
        if (largeChainId == null) rlp.encode(chainId) else rlp.encode(largeChainId)
        rlp.encode(address)
        // the encoder does not take negative values, which here are unsigned ones that use all 8 bytes
        if (nonce >= 0L) rlp.encode(nonce) else rlp.encode(nonce.toBigEndianBytes())
    }

    override fun rlpSize(): Int = with(RlpEncoder) {
        return sizeOfList(rlpListBodySize())
    }

    private fun rlpListBodySize(): Int = with(RlpEncoder) {
        return@with unsignedBodySize() + sizeOf(yParity) + sizeOf(r) + sizeOf(s)
    }

    private fun unsignedBodySize(): Int = with(RlpEncoder) {
        return@with (if (largeChainId == null) sizeOf(chainId) else sizeOf(largeChainId)) +
            sizeOf(address) +
            (if (nonce >= 0L) sizeOf(nonce) else 1 + Long.SIZE_BYTES)
    }

    operator fun component1(): Long = chainId
    operator fun component2(): Address = address
    operator fun component3(): Long = nonce
    operator fun component4(): Long = yParity
    operator fun component5(): BigInteger = r
    operator fun component6(): BigInteger = s

    /**
     * Copy this authorization, replacing the given fields. A chain ID that does not fit in [chainId] is kept unless
     * [chainId] is replaced.
     */
    fun copy(
        chainId: Long = this.chainId,
        address: Address = this.address,
        nonce: Long = this.nonce,
        yParity: Long = this.yParity,
        r: BigInteger = this.r,
        s: BigInteger = this.s,
    ): Authorization {
        val largeChainId = if (chainId == this.chainId) this.largeChainId else null
        return Authorization(chainId, largeChainId, address, nonce, yParity, r, s)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Authorization) return false

        return chainId == other.chainId &&
            largeChainId == other.largeChainId &&
            address == other.address &&
            nonce == other.nonce &&
            yParity == other.yParity &&
            r == other.r &&
            s == other.s
    }

    override fun hashCode(): Int {
        var result = largeChainId?.hashCode() ?: chainId.hashCode()
        result = 31 * result + address.hashCode()
        result = 31 * result + nonce.hashCode()
        result = 31 * result + yParity.hashCode()
        result = 31 * result + r.hashCode()
        result = 31 * result + s.hashCode()
        return result
    }

    override fun toString(): String {
        return "Authorization(chainId=${largeChainId ?: chainId}, address=$address, nonce=${nonce.toULong()}, " +
            "yParity=$yParity, r=$r, s=$s)"
    }

    companion object : RlpDecodable<Authorization> {
        /**
         * EIP-7702 MAGIC constant used in authorization signature hash calculation.
         */
        val MAGIC = "0x05".let { FastHex.decode(it) }

        /**
         * Half of the secp256k1 curve order, used to validate s values.
         */
        private val SECP256K1N_HALF = BigInteger("7FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF5D576E7357A4501DDFE92F46681B20A0", 16)

        /**
         * The nonce that EIP-7702 excludes, `2^64 - 1`.
         */
        private const val MAX_NONCE = -1L

        @JvmStatic
        override fun rlpDecode(rlp: RlpDecoder): Authorization? {
            val startPosition = rlp.position
            val ret = rlp.decodeListOrNull {
                if (!isNextUInt(32)) return error("Invalid authorization chainId")
                val isSmallChainId = isNextUInt(Long.SIZE_BYTES - 1)
                val chainId = if (isSmallChainId) decodeLongOrElse { return null } else ChainId.NONE
                val chainIdBig = if (isSmallChainId) null else decodeBigIntegerOrNull() ?: return null

                val address = decodeOrNull(Address) ?: return null
                if (!isNextUInt(Long.SIZE_BYTES)) return error("Invalid authorization nonce")
                val nonce = decodeLongOrElse { return null }
                if (!isNextUInt(1)) return error("Invalid authorization yParity")
                val yParity = decodeLongOrElse { return null }
                if (!isNextUInt(32)) return error("Invalid authorization r")
                val r = decodeBigIntegerOrNull() ?: return null
                if (!isNextUInt(32)) return error("Invalid authorization s")
                val s = decodeBigIntegerOrNull() ?: return null

                if (chainIdBig == null) {
                    Authorization(chainId, address, nonce, yParity, r, s)
                } else {
                    Authorization(chainIdBig, address, nonce, yParity, r, s)
                }
            } ?: return null

            // integers with leading zeros are invalid, and take more bytes than their encoding
            if (rlp.position - startPosition != ret.rlpSize()) {
                return rlp.error("Authorization has an integer with leading zeros")
            }
            return ret
        }

        /**
         * Whether the next element can be an unsigned integer of up to [maxBytes] bytes. A zero is an empty string, so
         * a single zero byte is not one.
         */
        private fun RlpDecoder.isNextUInt(maxBytes: Int): Boolean {
            return !isDone && (peekByte().toInt() and 0xff) in 1..RLP_EMPTY_STRING + maxBytes
        }

        private const val RLP_EMPTY_STRING = 0x80

        private fun isUInt256(value: BigInteger): Boolean {
            return value.signum() >= 0 && value.bitLength() <= 256
        }

        private fun Long.toBigEndianBytes(): ByteArray {
            return ByteArray(Long.SIZE_BYTES) { (this shr (56 - 8 * it)).toByte() }
        }
    }
}

object AuthorizationSerializer : KSerializer<Authorization> {
    override val descriptor: SerialDescriptor = Fields.serializer().descriptor

    override fun serialize(encoder: Encoder, value: Authorization) {
        val fields = Fields(value.chainIdBig, value.address, value.nonce, value.yParity, value.r, value.s)
        encoder.encodeSerializableValue(Fields.serializer(), fields)
    }

    override fun deserialize(decoder: Decoder): Authorization {
        val fields = decoder.decodeSerializableValue(Fields.serializer())
        return Authorization(fields.chainId, fields.address, fields.nonce, fields.yParity, fields.r, fields.s)
    }

    @Serializable
    @SerialName("io.ethers.core.types.Authorization")
    private class Fields(
        val chainId: HexBigInteger,
        val address: Address,
        @Serializable(with = HexUInt64Serializer::class) val nonce: Long,
        @Serializable(with = HexUInt64Serializer::class) val yParity: Long,
        val r: HexBigInteger,
        val s: HexBigInteger,
    )
}

/**
 * Same as [HexLongSerializer], but fails on values above 64 bits instead of dropping their high bits.
 */
private object HexUInt64Serializer : KSerializer<Long> by HexLongSerializer {
    override fun deserialize(decoder: Decoder): Long {
        val value = HexBigIntegerSerializer.deserialize(decoder)
        if (value.bitLength() > Long.SIZE_BITS) {
            throw SerializationException("Value does not fit in 64 bits: $value")
        }
        return value.toLong()
    }
}
