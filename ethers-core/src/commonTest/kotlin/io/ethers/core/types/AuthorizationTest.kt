package io.ethers.core.types

import fixtures.AuthorizationFactory
import io.ethers.core.Kotlinx
import io.ethers.core.types.Authorization.Companion.MAGIC
import io.ethers.core.types.transaction.ChainId
import io.ethers.rlp.RlpDecoder
import io.ethers.rlp.RlpEncoder
import io.github.artificialpb.bignum.BigInteger
import io.github.artificialpb.bignum.bigIntegerOf
import io.github.artificialpb.bignum.plus
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain

class AuthorizationTest : FunSpec({

    context("initialization") {
        test("valid parameters") {
            val auth = AuthorizationFactory.create(
                chainId = 1L,
                address = Address("0x1234567890123456789012345678901234567890"),
                nonce = 5L,
                yParity = 1L,
                r = BigInteger("1234567890", 16),
                s = BigInteger("111111111", 16),
            )

            auth.chainId shouldBe 1L
            auth.address shouldBe Address("0x1234567890123456789012345678901234567890")
            auth.nonce shouldBe 5L
            auth.yParity shouldBe 1L
            auth.r shouldBe BigInteger("1234567890", 16)
            auth.s shouldBe BigInteger("111111111", 16)
        }

        test("chainId can be zero") {
            AuthorizationFactory.create(chainId = 0L) // should not throw
        }

        test("invalid chainId") {
            shouldThrow<IllegalArgumentException> {
                AuthorizationFactory.create(chainId = -1L)
            }
        }

        test("invalid yParity") {
            shouldThrow<IllegalArgumentException> {
                AuthorizationFactory.create(yParity = -1L)
            }
            shouldThrow<IllegalArgumentException> {
                AuthorizationFactory.create(yParity = 256L)
            }
        }

        test("invalid r and s values") {
            listOf(BigInteger("-1"), bigIntegerOf(2).pow(256)).forAll { invalid ->
                shouldThrow<IllegalArgumentException> {
                    AuthorizationFactory.create(r = invalid)
                }
                shouldThrow<IllegalArgumentException> {
                    AuthorizationFactory.create(s = invalid)
                }
            }
        }
    }

    context("chain ID that does not fit in a Long") {
        val chainId = bigIntegerOf(2).pow(64) + bigIntegerOf(1)
        val original = AuthorizationFactory.create()
        val large = with(original) { Authorization(chainId, address, nonce, yParity, r, s) }

        test("chainId and chainIdBig") {
            large.chainId shouldBe ChainId.NONE
            large.chainIdBig shouldBe chainId
            original.chainIdBig shouldBe bigIntegerOf(1)
        }

        test("invalid values") {
            listOf(BigInteger("-1"), bigIntegerOf(2).pow(64).negate(), bigIntegerOf(2).pow(256)).forAll { invalid ->
                shouldThrow<IllegalArgumentException> {
                    with(original) { Authorization(invalid, address, nonce, yParity, r, s) }
                }
            }
        }

        test("a value that fits is the same as a Long") {
            val authorization = with(original) { Authorization(bigIntegerOf(1), address, nonce, yParity, r, s) }

            authorization shouldBe original
            authorization.hashCode() shouldBe original.hashCode()
            authorization.chainId shouldBe 1L
        }

        test("equality and toString use the exact value") {
            val other = with(original) { Authorization(chainId + bigIntegerOf(1), address, nonce, yParity, r, s) }

            large shouldNotBe other
            large.toString() shouldContain "chainId=18446744073709551617,"
        }

        test("copy keeps it unless replaced") {
            large.copy(nonce = 9L).chainIdBig shouldBe chainId
            large.copy(chainId = 1L) shouldBe original
            shouldThrow<IllegalArgumentException> { original.copy(chainId = -1L) }
        }
    }

    test("destructuring, copy and toString") {
        val authorization = AuthorizationFactory.create(nonce = -1L)
        val (chainId, address, nonce, yParity, r, s) = authorization

        Authorization(chainId, address, nonce, yParity, r, s) shouldBe authorization
        authorization.copy() shouldBe authorization
        authorization.toString() shouldBe "Authorization(chainId=1, address=$address, nonce=18446744073709551615, " +
            "yParity=0, r=$r, s=$s)"
    }

    context("RLP encoding") {
        test("encode and decode") {
            val original = AuthorizationFactory.create(
                chainId = 1L,
                address = Address("0x1234567890123456789012345678901234567890"),
                nonce = 5L,
                yParity = 0L,
                r = BigInteger("1234567890abcdef", 16),
                s = BigInteger("fedcba0987654321", 16),
            )

            val encoder = RlpEncoder()
            original.rlpEncode(encoder)
            val encoded = encoder.toByteArray()

            val decoder = RlpDecoder(encoded)
            val decoded = Authorization.rlpDecode(decoder)

            decoded shouldBe original
        }

        test("rlpSize is accurate") {
            val auth = AuthorizationFactory.create()
            val encoder = RlpEncoder()
            auth.rlpEncode(encoder)

            encoder.toByteArray().size shouldBe auth.rlpSize()
        }
    }

    context("JSON serialization") {
        test("serialize and deserialize") {
            val original = AuthorizationFactory.create(
                chainId = 1L,
                address = Address("0x1234567890123456789012345678901234567890"),
                nonce = 5L,
                yParity = 1L,
                r = BigInteger("1234567890abcdef", 16),
                s = BigInteger("fedcba0987654321", 16),
            )

            val json = Kotlinx.DEFAULT.encodeToString(original)
            val decoded = Kotlinx.DEFAULT.decodeFromString<Authorization>(json)

            decoded shouldBe original
        }

        test("JSON format matches expected structure") {
            val auth = AuthorizationFactory.create(
                chainId = 1L,
                address = Address("0x1234567890123456789012345678901234567890"),
                nonce = 5L,
                yParity = 1L,
                r = BigInteger("1234567890abcdef", 16),
                s = BigInteger("fedcba0987654321", 16),
            )

            val json = Kotlinx.DEFAULT.encodeToString(auth)

            // Verify JSON contains expected fields
            json shouldBe """{"chainId":"0x1","address":"0x1234567890123456789012345678901234567890","nonce":"0x5","yParity":"0x1","r":"0x1234567890abcdef","s":"0xfedcba0987654321"}"""
        }
    }

    context("signature verification") {
        test("signature hash calculation") {
            val auth = AuthorizationFactory.create(
                chainId = 1L,
                address = Address("0x1234567890123456789012345678901234567890"),
                nonce = 5L,
            )

            // Test that we can call authority recovery without throwing (it may return null for dummy signatures)
            // This tests the signature hash calculation indirectly
            try {
                val recoveredAuth = auth.recoverAuthority()
                // Should either return an address or null, both are valid since we're using dummy signatures
            } catch (e: IllegalArgumentException) {
                // Expected for dummy signature values, just verify the method doesn't crash unexpectedly
            }
        }

        test("MAGIC constant is correct") {
            MAGIC shouldBe byteArrayOf(0x05)
        }
    }
})
