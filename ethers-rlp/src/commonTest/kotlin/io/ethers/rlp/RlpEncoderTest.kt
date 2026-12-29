package io.ethers.rlp

import io.github.artificialpb.bignum.BigInteger
import io.github.artificialpb.bignum.bigIntegerOf
import io.github.artificialpb.bignum.toBigInteger
import io.github.artificialpb.bignum.unaryMinus
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import io.kotest.matchers.shouldBe

class RlpEncoderTest : FunSpec({
    test("fail if exact size of encoder is invalid") {
        val rlp = RlpEncoder(20, isExactSize = true)
        rlp.encode(1)

        shouldThrow<IllegalStateException> {
            rlp.toByteArray()
        }
    }

    context("encode - BigInteger") {
        context("success") {
            val maxUint256 = BigInteger("ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff", 16)
            withData(
                null to "80",
                bigIntegerOf(0) to "80",
                "130".toBigInteger() to "8182",
                BigInteger("73", 16) to "73",
                BigInteger("abc12841ff", 16) to "85abc12841ff",
                maxUint256 to "a0ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff",
            ) { (input, result) ->
                val encoder = RlpEncoder(1)
                encoder.encode(input)
                encoder.toHexString() shouldBe result
            }
        }

        test("failure - negative BigInteger value") {
            shouldThrow<IllegalArgumentException> {
                val encoder = RlpEncoder(1)
                encoder.encode(-bigIntegerOf(1))
            }
        }

        test("failure - too big BigInteger value") {
            shouldThrow<IllegalArgumentException> {
                val encoder = RlpEncoder(1)
                encoder.encode(bigIntegerOf(2).pow(256))
            }
        }
    }

    context("encode - Long") {
        context("success") {
            withData(
                0L to "80",
                0x20L to "20",
                0xabc12841ffL to "85abc12841ff",
                Long.MAX_VALUE to "887fffffffffffffff",
            ) { (input, result) ->
                val encoder = RlpEncoder(1)
                encoder.encode(input)
                encoder.toHexString() shouldBe result
            }
        }

        test("failure - negative Long value") {
            shouldThrow<IllegalArgumentException> {
                val encoder = RlpEncoder(1)
                encoder.encode(-1L)
            }
            shouldThrow<IllegalArgumentException> {
                RlpEncoder.sizeOf(-1L)
            }
        }
    }

    context("encode - ULong") {
        listOf(
            0UL to "80",
            Long.MAX_VALUE.toULong() + 1UL to "888000000000000000",
            ULong.MAX_VALUE to "88ffffffffffffffff",
        ).forEach { (input, result) ->
            test("$input") {
                RlpEncoder().encode(input).toByteArray().toHexString() shouldBe result
                RlpEncoder.sizeOf(input) shouldBe result.length / 2
            }
        }

        test("same as BigInteger around every power of two") {
            for (bit in 0 until ULong.SIZE_BITS) {
                val power = 1UL shl bit
                for (value in listOf(power - 1UL, power, power + 1UL)) {
                    val big = BigInteger(value.toString())
                    val encoded = RlpEncoder().encode(value).toByteArray()

                    encoded.toHexString() shouldBe RlpEncoder().encode(big).toByteArray().toHexString()
                    RlpEncoder.sizeOf(value) shouldBe encoded.size
                    RlpDecoder(encoded).decodeULong() shouldBe value

                    if (value <= Long.MAX_VALUE.toULong()) {
                        RlpEncoder().encode(value.toLong()).toByteArray().toHexString() shouldBe encoded.toHexString()
                        RlpEncoder.sizeOf(value.toLong()) shouldBe encoded.size
                    }
                }
            }
        }
    }

    context("encode - ByteArray") {
        withData(
            null to RLP_NULL.toByte().toHexString(),
            byteArrayOf() to RLP_NULL.toByte().toHexString(),
            byteArrayOf(0) to "0",
            byteArrayOf(123) to "7b",
            byteArrayOf(-128) to "8180",
            byteArrayOf(-85, -70) to "82abba",
            ByteArray(55) { -81 } to ("b7" + "af".repeat(55)),
            ByteArray(0xff + 1) { 109 } to ("b90100" + "6d".repeat(256)),
            ByteArray(0xffff + 2) { 71 } to ("ba010001" + "47".repeat(65537)),
        ) { (input, result) ->
            val encoder = RlpEncoder(1)
            encoder.encode(input)
            encoder.toHexString() shouldBe result
        }
    }

    context("encode - List") {
        test("empty list") {
            val encoder = RlpEncoder(1)
            encoder.encodeList(emptyList())
            encoder.toHexString() shouldBe "c0"
        }

        test("list of one") {
            val encoder = RlpEncoder(1)
            encoder.encodeList {
                encode(1)
            }
            encoder.toHexString() shouldBe "c101"
        }

        test("list of two longs") {
            val encoder = RlpEncoder(1)
            encoder.encodeList {
                encode(0xFFCCB5)
                encode(0xFFC0B5)
            }
            encoder.toHexString() shouldBe "c883ffccb583ffc0b5"
        }

        test("nested list") {
            val encoder = RlpEncoder(1)
            encoder.encodeList {
                encoder.encodeList {
                    encode(0xFFCCB5)
                    encode(0xFFC0B5)
                }
                encoder.encodeList {
                    encode(0xFFCCB5)
                    encode(0xFFC0B5)
                }
            }
            encoder.toHexString() shouldBe "d2c883ffccb583ffc0b5c883ffccb583ffc0b5"
        }

        test("nested list - using 'this' for nested list encoding") {
            val encoder = RlpEncoder(1)
            encoder.encodeList {
                this.encodeList {
                    encode(0xFFCCB5)
                    encode(0xFFC0B5)
                }

                this.encodeList {
                    encode(0xFFCCB5)
                    encode(0xFFC0B5)
                }
            }
            encoder.toHexString() shouldBe "d2c883ffccb583ffc0b5c883ffccb583ffc0b5"
        }

        test("list with many elements") {
            val encoder = RlpEncoder()
            encoder.encodeList {
                encode("dog".encodeToByteArray())
                encode("god".encodeToByteArray())
                encode("cat".encodeToByteArray())
                encode("tac".encodeToByteArray())
                encode("tac".encodeToByteArray())
                encode("tac".encodeToByteArray())
                encode("tac".encodeToByteArray())
                encode("tac".encodeToByteArray())
                encode("tac".encodeToByteArray())
                encode("tac".encodeToByteArray())
                encode("tac".encodeToByteArray())
                encode("tac".encodeToByteArray())
                encode("tac".encodeToByteArray())
                encode("tac".encodeToByteArray())
                encode("tac".encodeToByteArray())
                encode("tac".encodeToByteArray())
                encode("tac".encodeToByteArray())
            }
            encoder.toHexString() shouldBe "f84483646f6783676f64836361748374616383746163837461638374616383746163837461638374616383746163837461638374616383746163837461638374616383746163"
        }

        test("encode via RlpListAction") {
            val encoder = RlpEncoder()
            encoder.encodeList(
                -1,
                RlpListAction {
                    listOf("dog", "god", "cat", "tac", "tac").forEach { encoder.encode(it.encodeToByteArray()) }
                },
            )

            encoder.toHexString() shouldBe "d483646f6783676f64836361748374616383746163"
        }

        test("throw exception if manual list encoding is not finished before calling toByteArray()") {
            val encoder = RlpEncoder()
            encoder.startList()
            shouldThrow<IllegalStateException> {
                encoder.toByteArray()
            }
        }
    }
})

internal fun RlpEncoder.toHexString() = BigInteger(1, toByteArray()).toString(16)
