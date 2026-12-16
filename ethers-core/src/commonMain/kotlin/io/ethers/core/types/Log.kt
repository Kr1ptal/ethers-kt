package io.ethers.core.types

import io.ethers.core.HexIntSerializer
import io.ethers.core.HexLongSerializer
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * Contract log event.
 */
@Serializable
data class Log(
    val address: Address,
    val topics: List<Hash> = emptyList(),
    val data: Bytes,
    val blockHash: Hash,
    @Serializable(with = HexLongSerializer::class) val blockNumber: Long,
    @Serializable(with = BlockTimestampSerializer::class) val blockTimestamp: Long = -1L,
    val transactionHash: Hash,
    @Serializable(with = HexIntSerializer::class) val transactionIndex: Int,
    @Serializable(with = HexIntSerializer::class) val logIndex: Int,
    val removed: Boolean = false,
)

/** A node that doesn't know the timestamp may send it as null, which reads as `-1`, the same as leaving it out. */
internal object BlockTimestampSerializer : KSerializer<Long> {
    override val descriptor = HexLongSerializer.descriptor

    override fun serialize(encoder: Encoder, value: Long) = HexLongSerializer.serialize(encoder, value)

    @OptIn(ExperimentalSerializationApi::class)
    override fun deserialize(decoder: Decoder): Long {
        if (decoder.decodeNotNullMark()) return HexLongSerializer.deserialize(decoder)
        decoder.decodeNull()
        return -1L
    }
}
