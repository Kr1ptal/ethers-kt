package io.ethers.core.types

import io.ethers.core.FastHex
import io.ethers.core.HexBigIntegerSerializer
import io.ethers.core.HexLongSerializer
import io.ethers.crypto.Hashing
import io.ethers.crypto.Secp256k1
import io.ethers.rlp.RlpDecodable
import io.ethers.rlp.RlpDecoder
import io.ethers.rlp.RlpEncodable
import io.ethers.rlp.RlpEncoder
import io.github.artificialpb.bignum.BigInteger
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encoding.Decoder
import kotlin.jvm.JvmStatic

/**
 * EIP-7702 Authorization structure for SetCode transactions.
 * Each authorization allows a specific address to execute code on behalf of the authority.
 *
 * @property chainId the chain ID, or `0` if valid on any chain.
 * @property nonce the nonce of the authority, as an unsigned 64-bit integer.
 */
@Serializable
data class Authorization(
    @Serializable(with = HexUInt64Serializer::class) val chainId: Long,
    val address: Address,
    @Serializable(with = HexUInt64Serializer::class) val nonce: Long,
    @Serializable(with = HexUInt64Serializer::class) val yParity: Long,
    @Serializable(with = HexBigIntegerSerializer::class) val r: BigInteger,
    @Serializable(with = HexBigIntegerSerializer::class) val s: BigInteger,
) : RlpEncodable {
    init {
        require(chainId >= 0L) { "chainId must be 0 or positive" }
        require(yParity in 0L..0xffL) { "yParity must be an unsigned 8-bit integer" }
        require(isUInt256(r)) { "r must be an unsigned 256-bit integer" }
        require(isUInt256(s)) { "s must be an unsigned 256-bit integer" }
    }

    /**
     * Recover the authority address from this authorization signature.
     *
     * @return the recovered authority address, or null if the signature or [nonce] is invalid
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
        rlp.encode(chainId)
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
        return@with sizeOf(chainId) +
            sizeOf(address) +
            (if (nonce >= 0L) sizeOf(nonce) else 1 + Long.SIZE_BYTES)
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
         * The nonce `2^64 - 1`, which is never valid.
         */
        private const val MAX_NONCE = -1L

        @JvmStatic
        override fun rlpDecode(rlp: RlpDecoder): Authorization? {
            val startPosition = rlp.position
            val ret = rlp.decodeListOrNull {
                if (!isNextUInt(Long.SIZE_BYTES)) return error("Invalid authorization chainId")
                val chainId = decodeLongOrElse { return null }
                if (chainId < 0L) return error("Invalid authorization chainId")
                val address = decodeOrNull(Address) ?: return null
                if (!isNextUInt(Long.SIZE_BYTES)) return error("Invalid authorization nonce")
                val nonce = decodeLongOrElse { return null }
                if (!isNextUInt(1)) return error("Invalid authorization yParity")
                val yParity = decodeLongOrElse { return null }
                if (!isNextUInt(32)) return error("Invalid authorization r")
                val r = decodeBigIntegerOrNull() ?: return null
                if (!isNextUInt(32)) return error("Invalid authorization s")
                val s = decodeBigIntegerOrNull() ?: return null

                Authorization(chainId, address, nonce, yParity, r, s)
            } ?: return null

            // integers with leading zeros are invalid, and take more bytes than their encoding
            if (rlp.position - startPosition != ret.rlpSize()) {
                return rlp.error("Authorization has an integer with leading zeros")
            }
            return ret
        }

        /**
         * Whether the next element can be an unsigned integer of up to [maxBytes] bytes.
         */
        private fun RlpDecoder.isNextUInt(maxBytes: Int): Boolean {
            // zero is encoded as an empty string, so a zero byte is not valid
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

/**
 * Encodes/decodes a [Long] as an unsigned 0x-prefixed hex string. Fails on values above 64 bits.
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
