package io.ethers.core.types

import io.ethers.core.FastHex
import io.ethers.core.Kotlinx
import io.ethers.core.types.transaction.TransactionSigned
import io.ethers.core.types.transaction.TransactionUnsigned
import io.ethers.crypto.Hashing
import io.ethers.crypto.Secp256k1
import io.ethers.rlp.RlpDecoder
import io.ethers.rlp.RlpEncoder
import io.github.artificialpb.bignum.BigInteger
import io.github.artificialpb.bignum.bigIntegerOf
import io.github.artificialpb.bignum.minus
import io.github.artificialpb.bignum.plus
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

class AuthorizationDecodingTest : FunSpec({
    context("authorization skipped by the chain") {
        listOf(
            "y parity 2" to Tuple(yParity = bigIntegerOf(2)),
            "y parity 27" to Tuple(yParity = bigIntegerOf(27)),
            "max y parity" to Tuple(yParity = MAX_UINT8),
            "s just above half of the curve order" to Tuple(s = HALF_N + bigIntegerOf(1)),
            "max s" to Tuple(s = MAX_UINT256),
            "zero s" to Tuple(s = bigIntegerOf(0)),
            "zero r" to Tuple(r = bigIntegerOf(0)),
            "max r" to Tuple(r = MAX_UINT256),
            "max nonce" to Tuple(nonce = MAX_UINT64),
            "all fields at their max" to Tuple(MAX_UINT256, MAX_UINT64, MAX_UINT8, MAX_UINT256, MAX_UINT256),
        ).forEach { (name, tuple) ->
            test("$name: RLP") {
                val raw = tuple.toSignedTransactionRlp()
                val tx = TransactionSigned.rlpDecode(raw).shouldNotBeNull()

                tx.toRlp().toHexString() shouldBe raw.toHexString()
                tx.hash shouldBe Hash(Hashing.keccak256(raw))
                tx.authorizationList!!.single().recoverAuthority() shouldBe null

                // the same transaction without a signature
                TransactionUnsigned.rlpDecode(RlpDecoder(raw)) shouldBe tx.tx
            }

            test("$name: JSON") {
                val tx = Kotlinx.DEFAULT.decodeFromString<RPCTransaction>(tuple.toTransactionJson())
                val authorization = tx.authorizationList!!.single()

                authorization.toRlp().toHexString() shouldBe tuple.toRlp().toHexString()
                Kotlinx.DEFAULT.encodeToString(authorization) shouldBe tuple.toJson()
                authorization.recoverAuthority() shouldBe null
            }

            test("$name: block with full transactions") {
                val block = Kotlinx.DEFAULT.decodeFromString<BlockWithTransactions>(tuple.toBlockJson())
                val authorization = block.transactions.single().authorizationList!!.single()

                authorization.toRlp().toHexString() shouldBe tuple.toRlp().toHexString()
            }
        }
    }

    context("signed authorization with values at the limits") {
        listOf(
            "chain ID 0" to Tuple(chainId = bigIntegerOf(0)),
            "chain ID 2^63" to Tuple(chainId = TWO.pow(63)),
            "chain ID 2^64 + 1" to Tuple(chainId = TWO.pow(64) + bigIntegerOf(1)),
            "chain ID 2^256 - 1" to Tuple(chainId = MAX_UINT256),
            "nonce 2^63 - 1" to Tuple(nonce = MAX_INT64),
            "nonce 2^63" to Tuple(nonce = TWO.pow(63)),
            "nonce 2^64 - 2" to Tuple(nonce = MAX_UINT64 - bigIntegerOf(1)),
        ).forEach { (name, unsigned) ->
            test(name) {
                val key = Secp256k1.SigningKey(bigIntegerOf(1))
                val signer = Address(Secp256k1.publicKeyToAddress(key.publicKey))
                val signature = key.signHash(unsigned.signatureHash())
                val tuple = unsigned.copy(yParity = bigIntegerOf(signature.v), r = signature.r, s = signature.s)

                val raw = tuple.toSignedTransactionRlp()
                val fromRlp = TransactionSigned.rlpDecode(raw).shouldNotBeNull()
                fromRlp.toRlp().toHexString() shouldBe raw.toHexString()
                fromRlp.authorizationList!!.single().recoverAuthority() shouldBe signer

                val fromJson = Kotlinx.DEFAULT.decodeFromString<BlockWithTransactions>(tuple.toBlockJson())
                    .transactions.single().authorizationList!!.single()
                fromJson shouldBe fromRlp.authorizationList.single()
                fromJson.verifyAuthority(signer) shouldBe true
                Kotlinx.DEFAULT.encodeToString(fromJson) shouldBe tuple.toJson()
            }
        }
    }

    context("authorization that fails to decode") {
        listOf(
            "chain ID above 256 bits" to Tuple(chainId = TWO.pow(256)),
            "nonce above 64 bits" to Tuple(nonce = TWO.pow(64)),
            "y parity above 8 bits" to Tuple(yParity = TWO.pow(8)),
            "r above 256 bits" to Tuple(r = TWO.pow(256)),
            "s above 256 bits" to Tuple(s = TWO.pow(256)),
        ).forEach { (name, tuple) ->
            test("$name: RLP") {
                // null, or an exception if the constructor rejects the value
                val result = runCatching { TransactionSigned.rlpDecode(tuple.toSignedTransactionRlp()) }

                result.getOrNull() shouldBe null
                result.exceptionOrNull()?.shouldBeInstanceOf<IllegalArgumentException>()
            }

            test("$name: JSON") {
                shouldThrow<IllegalArgumentException> {
                    Kotlinx.DEFAULT.decodeFromString<RPCTransaction>(tuple.toTransactionJson())
                }
            }
        }

        // chain ID 1, zero address, nonce 0, y parity 0, r 1, s 1
        val address = "94" + "00".repeat(20)
        listOf(
            "chain ID with a leading zero" to "dc820001${address}80800101",
            "nonce with a leading zero" to "dc01${address}820001800101",
            "zero encoded as a zero byte" to "da01${address}00800101",
            "19-byte address" to "d90193" + "00".repeat(19) + "80800101",
            "missing address" to "c60180" + "80800101",
            "missing s" to "d901${address}808001",
            "additional field" to "db01${address}8080010101",
            "list as a field" to "da01${address}80c00101",
            "truncated" to "da01${address}8080",
        ).forEach { (name, hex) ->
            test(name) {
                Authorization.rlpDecode(hex.hexToByteArray()) shouldBe null
            }
        }

        test("the malformed encodings above differ from a valid one") {
            val hex = "da01${address}80800101"
            Authorization.rlpDecode(hex.hexToByteArray()).shouldNotBeNull().toRlp().toHexString() shouldBe hex
        }
    }
})

private val TWO = bigIntegerOf(2)
private val MAX_UINT8 = TWO.pow(8) - bigIntegerOf(1)
private val MAX_INT64 = TWO.pow(63) - bigIntegerOf(1)
private val MAX_UINT64 = TWO.pow(64) - bigIntegerOf(1)
private val MAX_UINT256 = TWO.pow(256) - bigIntegerOf(1)
private val HALF_N = BigInteger("7FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF5D576E7357A4501DDFE92F46681B20A0", 16)

/** The raw fields of an authorization, encoded without going through [Authorization]. */
private data class Tuple(
    val chainId: BigInteger = bigIntegerOf(1),
    val nonce: BigInteger = bigIntegerOf(5),
    val yParity: BigInteger = bigIntegerOf(1),
    val r: BigInteger = BigInteger("1234567890abcdef", 16),
    val s: BigInteger = BigInteger("fedcba0987654321", 16),
) {
    private val address = Address("0x1234567890123456789012345678901234567890")

    fun toRlp(): ByteArray = RlpEncoder().also(::encode).toByteArray()

    private fun encode(rlp: RlpEncoder) {
        rlp.encodeList {
            uint(chainId)
            encode(address)
            uint(nonce)
            uint(yParity)
            uint(r)
            uint(s)
        }
    }

    // as bytes, because the encoder does not take integers above 256 bits
    private fun RlpEncoder.uint(value: BigInteger) {
        encode(value.toByteArray().dropWhile { it == 0.toByte() }.toByteArray())
    }

    fun signatureHash(): ByteArray {
        val rlp = RlpEncoder()
        rlp.appendRaw(0x05)
        rlp.encodeList {
            uint(chainId)
            encode(address)
            uint(nonce)
        }
        return Hashing.keccak256(rlp.toByteArray())
    }

    fun toSignedTransactionRlp(): ByteArray {
        val rlp = RlpEncoder()
        rlp.appendRaw(0x04)
        rlp.encodeList {
            encode(1L)
            encode(7L)
            encode(1_000_000_000L)
            encode(20_000_000_000L)
            encode(100_000L)
            encode(address)
            encode(0L)
            encode(ByteArray(0))
            encodeList { }
            encodeList { this@Tuple.encode(this) }
            encode(1L)
            encode(1234L)
            encode(5678L)
        }
        return rlp.toByteArray()
    }

    fun toJson(): String {
        return """{"chainId":"${hex(chainId)}","address":"$address","nonce":"${hex(nonce)}",""" +
            """"yParity":"${hex(yParity)}","r":"${hex(r)}","s":"${hex(s)}"}"""
    }

    private fun hex(value: BigInteger) = FastHex.encodeWithPrefix(value)

    fun toTransactionJson(): String {
        return """
            {
              "blockHash": "$HASH",
              "blockNumber": "0x1",
              "transactionIndex": "0x0",
              "hash": "$HASH",
              "from": "$address",
              "to": "$address",
              "value": "0x0",
              "nonce": "0x7",
              "gas": "0x186a0",
              "gasPrice": "0x4a817c800",
              "maxFeePerGas": "0x4a817c800",
              "maxPriorityFeePerGas": "0x3b9aca00",
              "input": "0x",
              "type": "0x4",
              "accessList": [],
              "authorizationList": [${toJson()}],
              "chainId": "0x1",
              "v": "0x1",
              "yParity": "0x1",
              "r": "0x4d2",
              "s": "0x162e"
            }
        """.trimIndent()
    }

    fun toBlockJson(): String {
        return """
            {
              "baseFeePerGas": "0x1",
              "difficulty": "0x0",
              "extraData": "0x",
              "gasLimit": "0x1c9c364",
              "gasUsed": "0x186a0",
              "hash": "$HASH",
              "logsBloom": "0x${"00".repeat(256)}",
              "miner": "$address",
              "mixHash": "$HASH",
              "nonce": "0x0",
              "number": "0x1",
              "parentHash": "$HASH",
              "receiptsRoot": "$HASH",
              "sha3Uncles": "$HASH",
              "size": "0x100",
              "stateRoot": "$HASH",
              "timestamp": "0x6527e5fb",
              "transactions": [${toTransactionJson()}],
              "transactionsRoot": "$HASH",
              "uncles": [],
              "withdrawals": [],
              "withdrawalsRoot": "$HASH"
            }
        """.trimIndent()
    }

    companion object {
        private val HASH = "0x" + "11".repeat(32)
    }
}
