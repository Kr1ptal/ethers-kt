package io.ethers.abi

import io.ethers.abi.eip712.EIP712Domain
import io.ethers.abi.eip712.EIP712TypedData
import io.ethers.core.types.Address
import io.ethers.core.types.Bytes
import io.github.artificialpb.bignum.BigInteger
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class AbiJsonTest : FunSpec({
    val address = Address("0xdeadeadeadeadeadeadeadeadeadeadeadeadead")
    val max = BigInteger("115792089237316195423570985008687907853269984665640564039457584007913129639935")
    val minInt = BigInteger("-57896044618658097711785492504343953926634992332820282019728792003956564819968")
    val maxInt = BigInteger("57896044618658097711785492504343953926634992332820282019728792003956564819967")

    fun json(text: String) = Json.parseToJsonElement(text)
    fun decodeFailure(type: AbiType<*>, text: String) = shouldThrow<AbiJsonException> { AbiJson.decode(type, json(text)) }

    context("values round-trip") {
        listOf(
            Triple(AbiType.Address, address, "\"0xdeadeadeadeadeadeadeadeadeadeadeadeadead\""),
            Triple(AbiType.Bool, true, "true"),
            Triple(AbiType.Bool, false, "false"),
            Triple(AbiType.String, "a \"quoted\" ✓", "\"a \\\"quoted\\\" ✓\""),
            Triple(AbiType.String, "", "\"\""),
            Triple(AbiType.Bytes, Bytes("0x00ff"), "\"0x00ff\""),
            Triple(AbiType.Bytes, Bytes.EMPTY, "\"0x\""),
            Triple(AbiType.FixedBytes(4), Bytes("0x00abcdef"), "\"0x00abcdef\""),
            Triple(AbiType.UInt(8), BigInteger("255"), "\"255\""),
            Triple(AbiType.UInt(256), BigInteger("0"), "\"0\""),
            Triple(AbiType.UInt(256), max, "\"$max\""),
            Triple(AbiType.Int(8), BigInteger("-128"), "\"-128\""),
            Triple(AbiType.Int(256), minInt, "\"$minInt\""),
            Triple(AbiType.Int(256), maxInt, "\"$maxInt\""),
            Triple(AbiType.Array(AbiType.UInt(8)), emptyList<Any>(), "[]"),
            Triple(AbiType.FixedArray(2, AbiType.Array(AbiType.Bool)), listOf(listOf(true), listOf()), "[[true],[]]"),
            Triple(AbiType.Tuple(AbiType.UInt(8), AbiType.String), listOf(BigInteger("1"), "x"), "[\"1\",\"x\"]"),
        ).forEach { (type, value, expected) ->
            test("${type.abiType}: ${expected.take(60)}") {
                AbiJson.encode(type, value).toString() shouldBe expected
                AbiJson.decode(type, json(expected)) shouldBe value
            }
        }
    }

    context("accepted input variants") {
        test("JSON integers, without losing precision") {
            AbiJson.decode(AbiType.UInt(256), json("$max")) shouldBe max
            AbiJson.decode(AbiType.Int(8), json("-1")) shouldBe BigInteger("-1")
        }

        test("boolean strings and mixed case hex") {
            AbiJson.decode(AbiType.Bool, json("\"true\"")) shouldBe true
            AbiJson.decode(AbiType.Address, json("\"0xDeaDeadeadeadeadeadeadeadeadeadeadeadead\"")) shouldBe address
        }
    }

    context("rejected input") {
        listOf(
            AbiType.UInt(8) to "\"256\"",
            AbiType.UInt(8) to "\"-1\"",
            AbiType.Int(8) to "\"128\"",
            AbiType.Int(8) to "\"-129\"",
            AbiType.UInt(256) to "\"${max}0\"",
            AbiType.UInt(256) to "\"115792089237316195423570985008687907853269984665640564039457584007913129639936\"",
            AbiType.UInt(256) to "\"-0\"",
            AbiType.UInt(256) to "\"01\"",
            AbiType.UInt(256) to "\"+1\"",
            AbiType.UInt(256) to "\"0x1\"",
            AbiType.UInt(256) to "\"\"",
            AbiType.UInt(256) to "1.0",
            AbiType.UInt(256) to "1e3",
            AbiType.UInt(256) to "null",
            AbiType.UInt(256) to "true",
            AbiType.Bool to "1",
            AbiType.Bool to "null",
            AbiType.String to "1",
            AbiType.String to "null",
            AbiType.Address to "\"0xdead\"",
            AbiType.Address to "\"deadeadeadeadeadeadeadeadeadeadeadeadead\"",
            AbiType.Bytes to "\"0xabc\"",
            AbiType.Bytes to "\"0xzz\"",
            AbiType.Bytes to "\"\"",
            AbiType.FixedBytes(4) to "\"0xabcdef\"",
            AbiType.Array(AbiType.Bool) to "{}",
            AbiType.FixedArray(2, AbiType.Bool) to "[true]",
            AbiType.Tuple(AbiType.Bool) to "[true,true]",
        ).forEach { (type, text) ->
            test("${type.abiType}: ${text.take(60)}") { decodeFailure(type, text).path shouldBe "" }
        }
    }

    context("values that do not match their type are not encoded") {
        listOf(
            AbiType.UInt(8) to BigInteger("256"),
            AbiType.UInt(256) to BigInteger("-1"),
            AbiType.Int(8) to BigInteger("128"),
            AbiType.FixedBytes(4) to Bytes("0x00"),
            AbiType.FixedArray(2, AbiType.Bool) to listOf(true),
            AbiType.Bool to "true",
        ).forEach { (type, value) ->
            test("${type.abiType}: $value") { shouldThrow<AbiJsonException> { AbiJson.encode(type, value) } }
        }
    }

    context("structs") {
        val batch = Batch(listOf(Item(address, BigInteger("1"), true), Item(Address.ZERO, max, false)))
        val text = """{"items":[{"owner":"$address","class":"1","done":true},{"owner":"${Address.ZERO}","class":"$max","done":false}]}"""

        test("a hand-written struct round-trips, keyed by ABI names in order") {
            Json.encodeToString(BatchJson, batch) shouldBe text
            Json.decodeFromString(BatchJson, text) shouldBe batch
            Json.decodeFromString(ListSerializer(BatchJson), "[$text]") shouldBe listOf(batch)
        }

        test("the message of EIP-712 typed data created from a struct reads back into it") {
            val typedData = Json.encodeToString(EIP712TypedData.serializer(), batch.toEIP712TypedData(EIP712Domain(name = "Test")))
            BatchJson.fromJson(json(typedData).jsonObject.getValue("message")) shouldBe batch
        }

        test("errors locate the offending value") {
            val error = shouldThrow<AbiJsonException> { Json.decodeFromString(BatchJson, text.replace("\"$max\"", "\"x\"")) }
            error.path shouldBe "items[1].class"
            error.message shouldBe "items[1].class: Expected a decimal string or JSON integer for uint256, got \"x\""

            shouldThrow<AbiJsonException> { BatchJson.toJson(Batch(listOf(Item(address, BigInteger("-1"), true)))) }.path shouldBe "items[0].class"
        }

        test("a missing field is rejected") {
            shouldThrow<AbiJsonException> { BatchJson.fromJson(json("""{"items":[{"owner":"$address","class":"1"}]}""")) }.path shouldBe "items[0].done"
            shouldThrow<AbiJsonException> { BatchJson.fromJson(json("[]")) }
        }

        test("an unknown key is rejected, at any depth, unless unknown keys are ignored") {
            val extended = text.replaceFirst("\"done\"", "\"extra\":null,\"done\"")
            val error = shouldThrow<AbiJsonException> { Json.decodeFromString(BatchJson, extended) }
            error.path shouldBe "items[0]"
            error.reason shouldBe "Unknown field 'extra' of Item"
            Json { ignoreUnknownKeys = true }.decodeFromString(BatchJson, extended) shouldBe batch
        }
    }
})

private object BatchJson : StructJsonSerializer<Batch>("Batch", Batch)

private data class Batch(val items: List<Item>) : ContractStruct {
    override val tuple: List<Any> = listOf(items)
    override val abiType get() = abi

    companion object : StructFactory<Batch> {
        override val abi = AbiType.Struct(Batch::class, ::fromTuple, AbiType.Struct.Field("items", AbiType.Array(Item)))

        @Suppress("UNCHECKED_CAST")
        override fun fromTuple(data: List<Any>) = Batch(data[0] as List<Item>)
    }
}

private data class Item(val owner: Address, val clazz: BigInteger, val done: Boolean) : ContractStruct {
    override val tuple: List<Any> = listOf(owner, clazz, done)
    override val abiType get() = abi

    companion object : StructFactory<Item> {
        override val abi = AbiType.Struct(
            Item::class,
            ::fromTuple,
            AbiType.Struct.Field("owner", AbiType.Address),
            AbiType.Struct.Field("class", AbiType.UInt(256)),
            AbiType.Struct.Field("done", AbiType.Bool),
        )

        override fun fromTuple(data: List<Any>) = Item(data[0] as Address, data[1] as BigInteger, data[2] as Boolean)
    }
}
