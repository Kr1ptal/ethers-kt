package io.ethers.abi.eip712

import io.ethers.abi.AbiCodec
import io.ethers.abi.AbiType
import io.ethers.core.Kotlinx
import io.ethers.core.types.Address
import io.ethers.core.types.Bytes
import io.ethers.core.types.Hash
import io.github.artificialpb.bignum.BigInteger
import io.github.artificialpb.bignum.bigIntegerOf
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class EIP712DomainTest : FunSpec({
    test("tuple contains only non-null fields in correct order") {
        val domain = EIP712Domain(
            name = "TestDApp",
            version = "1.0",
            chainId = bigIntegerOf(1),
            verifyingContract = Address.ZERO,
            salt = Bytes("0000000000000000000000000000000000000000000000000000000000000001"),
        )

        domain.tuple shouldBe listOf(
            "TestDApp",
            "1.0",
            bigIntegerOf(1),
            Address.ZERO,
            Bytes("0000000000000000000000000000000000000000000000000000000000000001"),
        )
    }

    test("tuple contains only non-null fields when some are null") {
        val domain = EIP712Domain(
            name = "TestDApp",
            chainId = bigIntegerOf(1),
            salt = Bytes("0000000000000000000000000000000000000000000000000000000000000001"),
        )

        domain.tuple shouldBe listOf(
            "TestDApp",
            bigIntegerOf(1),
            Bytes("0000000000000000000000000000000000000000000000000000000000000001"),
        )
    }

    test("abiType contains only non-null fields") {
        val domain = EIP712Domain(
            name = "TestDApp",
            chainId = bigIntegerOf(1),
        )

        val abiType = domain.abiType
        abiType.fields shouldContainExactlyInAnyOrder listOf(
            AbiType.Struct.Field("name", AbiType.String),
            AbiType.Struct.Field("chainId", AbiType.UInt(256)),
        )
    }

    test("abiType contains all fields when all are present") {
        val domain = EIP712Domain(
            name = "TestDApp",
            version = "1.0",
            chainId = bigIntegerOf(1),
            verifyingContract = Address.ZERO,
            salt = Bytes("0000000000000000000000000000000000000000000000000000000000000001"),
        )

        val abiType = domain.abiType
        abiType.fields shouldContainExactlyInAnyOrder listOf(
            AbiType.Struct.Field("name", AbiType.String),
            AbiType.Struct.Field("version", AbiType.String),
            AbiType.Struct.Field("chainId", AbiType.UInt(256)),
            AbiType.Struct.Field("verifyingContract", AbiType.Address),
            AbiType.Struct.Field("salt", AbiType.FixedBytes(32)),
        )
    }

    test("empty domain has empty abiType fields") {
        val domain = EIP712Domain()

        domain.abiType.fields shouldBe emptyList()
        domain.tuple shouldBe emptyList()
    }

    test("has correct root type") {
        val domain = EIP712Domain(
            name = "TestDApp",
            version = "1.0",
            chainId = bigIntegerOf(1),
        )

        domain.abiType.eip712RootType shouldBe "EIP712Domain(string name,string version,uint256 chainId)"
    }

    test("has correct separator hash") {
        val domain = EIP712Domain(
            "Seaport",
            "1.1",
            bigIntegerOf(1),
            Address("0x00000000006c3852cbEf3e08E8dF289169EdE581"),
        )

        // Should not throw and should return a 32-byte hash
        val hash = Hash(domain.separator)
        hash shouldBe Hash("0xb50c8913581289bd2e066aeef89fceb9615d490d673131fd1a7047436706834e")
    }

    context("JSON deserialization edge cases") {
        test("unknown JSON field is silently ignored") {
            val json = """{"name":"TestDApp","version":"1.0","extraField":"should be ignored"}"""
            val domain = Kotlinx.DEFAULT.decodeFromString<EIP712Domain>(json)

            domain.name shouldBe "TestDApp"
            domain.version shouldBe "1.0"
            domain.chainId shouldBe null
            domain.verifyingContract shouldBe null
            domain.salt shouldBe null
        }

        test("null JSON values produce null fields") {
            val json = """{"name":null,"version":null}"""
            val domain = Kotlinx.DEFAULT.decodeFromString<EIP712Domain>(json)

            domain.name shouldBe null
            domain.version shouldBe null
            domain.chainId shouldBe null
            domain.verifyingContract shouldBe null
            domain.salt shouldBe null
        }

        test("empty JSON object produces domain with all nulls") {
            val json = """{}"""
            val domain = Kotlinx.DEFAULT.decodeFromString<EIP712Domain>(json)

            domain shouldBe EIP712Domain()
        }

        test("non-object input throws") {
            shouldThrow<IllegalArgumentException> {
                Kotlinx.DEFAULT.decodeFromString<EIP712Domain>("\"just a string\"")
            }
        }
    }

    context("JSON serialization") {
        test("roundtrip serialization of EIP712Domain") {
            val domain = EIP712Domain(
                name = "TestDApp",
                version = "1.0.0",
                chainId = bigIntegerOf(137),
                verifyingContract = Address("0x3333333333333333333333333333333333333333"),
                salt = null,
            )

            val json = Kotlinx.DEFAULT.encodeToString(domain)
            val deserialized = Kotlinx.DEFAULT.decodeFromString<EIP712Domain>(json)

            deserialized shouldBe domain
        }

        test("serializes null fields correctly") {
            val domain = EIP712Domain(name = "TestOnly")

            val json = Kotlinx.DEFAULT.encodeToString(domain)
            val deserialized = Kotlinx.DEFAULT.decodeFromString<EIP712Domain>(json)

            deserialized.name shouldBe "TestOnly"
            deserialized.version shouldBe null
            deserialized.chainId shouldBe null
            deserialized.verifyingContract shouldBe null
            deserialized.salt shouldBe null
        }

        test("serializes all fields when present") {
            val domain = EIP712Domain(
                name = "FullDApp",
                version = "2.1.0",
                chainId = bigIntegerOf(1337),
                verifyingContract = Address("0x4444444444444444444444444444444444444444"),
                salt = Bytes("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"),
            )

            val json = Kotlinx.DEFAULT.encodeToString(domain)
            val jsonObj = Kotlinx.DEFAULT.parseToJsonElement(json).jsonObject

            // Verify JSON structure
            ("name" in jsonObj) shouldBe true
            ("version" in jsonObj) shouldBe true
            ("chainId" in jsonObj) shouldBe true
            ("verifyingContract" in jsonObj) shouldBe true
            ("salt" in jsonObj) shouldBe true

            // Verify values are properly formatted
            jsonObj["name"]!!.jsonPrimitive.content shouldBe "FullDApp"
            jsonObj["version"]!!.jsonPrimitive.content shouldBe "2.1.0"
            jsonObj["chainId"]!!.jsonPrimitive.content shouldBe "1337"
            jsonObj["verifyingContract"]!!.jsonPrimitive.content shouldBe "0x4444444444444444444444444444444444444444"
            jsonObj["salt"]!!.jsonPrimitive.content shouldBe "0x0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

            // Verify roundtrip
            val deserialized = Kotlinx.DEFAULT.decodeFromString<EIP712Domain>(json)
            deserialized shouldBe domain
        }
    }

    context("struct type and separator caching") {
        test("domains with the same fields share the struct type") {
            val a = EIP712Domain(name = "A", chainId = bigIntegerOf(1))
            val b = EIP712Domain(name = "B", chainId = bigIntegerOf(2))
            val c = EIP712Domain(name = "A", version = "1")

            a.abiType shouldBeSameInstanceAs b.abiType
            a.abiType shouldNotBe c.abiType
            a.abiType.eip712RootType shouldBe "EIP712Domain(string name,uint256 chainId)"
            c.abiType.eip712RootType shouldBe "EIP712Domain(string name,string version)"
            Hash(a.separator) shouldNotBe Hash(b.separator)
        }

        test("shared struct type decodes each field combination") {
            val salt = Bytes("0x0000000000000000000000000000000000000000000000000000000000000001")
            val domains = listOf(
                EIP712Domain(name = "A"),
                EIP712Domain(version = "1", verifyingContract = Address.ZERO),
                EIP712Domain(chainId = bigIntegerOf(5), salt = salt),
                EIP712Domain("A", "1", bigIntegerOf(1), Address("0x00000000006c3852cbEf3e08E8dF289169EdE581"), salt),
            )

            for (domain in domains) {
                val encoded = AbiCodec.encode(domain.abiType, domain)
                AbiCodec.decode(domain.abiType, encoded) shouldBe domain
            }
        }

        test("separator is cached and matches the struct hash") {
            val domain = EIP712Domain("Seaport", "1.1", bigIntegerOf(1), Address("0x00000000006c3852cbEf3e08E8dF289169EdE581"))

            domain.separator shouldBeSameInstanceAs domain.separator
            Hash(domain.separator) shouldBe Hash(EIP712Codec.hashStruct(domain))
            Hash(EIP712Domain("Seaport", "1.1", bigIntegerOf(1), Address("0x00000000006c3852cbEf3e08E8dF289169EdE581")).separator) shouldBe
                Hash("0xb50c8913581289bd2e066aeef89fceb9615d490d673131fd1a7047436706834e")
        }
    }
})
