package io.ethers.abigen

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.File
import java.nio.file.Files

class EIP712TypesBuilderTest : FunSpec({
    val source = "src/main/eip712/Orders.json"

    fun parse(json: String) = EIP712TypesBuilder.fromJson(json, source)

    fun parseError(json: String): String = shouldThrow<IllegalArgumentException> { parse(json) }.message!!

    context("input formats") {
        val types = """{"Order":[{"name":"maker","type":"address"}],"Fill":[{"name":"order","type":"Order"}]}"""

        test("bare types object") {
            parse(types).structNames.toList() shouldContainExactly listOf("Order", "Fill")
        }

        test("full typed-data document, ignoring domain, message and primaryType") {
            val document = """
                {
                  "primaryType": "Fill",
                  "domain": {"name": "Exchange", "chainId": 1},
                  "message": {"order": {"maker": "0x0000000000000000000000000000000000000000"}},
                  "types": $types
                }
            """

            val parsed = parse(document)
            parsed.structNames.toList() shouldContainExactly listOf("Order", "Fill")
            parsed.component("Fill") shouldBe parse(types).component("Fill")
        }

        test("EIP712Domain is skipped") {
            val parsed = parse(
                """{"EIP712Domain":[{"name":"name","type":"string"}],"Order":[{"name":"maker","type":"address"}]}""",
            )

            parsed.structNames.toList() shouldContainExactly listOf("Order")
        }

        test("nested references translate to the ABI components of the equivalent Solidity struct") {
            val parsed = parse(
                """
                {
                  "Book": [{"name":"orders","type":"Order[][3]"},{"name":"ids","type":"uint256[2]"}],
                  "Order": [{"name":"maker","type":"address"}]
                }
                """,
            )

            val order = listOf(JsonAbiItem.Component(type = "address", name = "maker"))
            parsed.component("Book") shouldBe JsonAbiItem.Component(
                type = "tuple",
                internalType = "struct Book",
                components = listOf(
                    JsonAbiItem.Component(
                        type = "tuple[][3]",
                        internalType = "struct Order[][3]",
                        name = "orders",
                        components = order,
                    ),
                    JsonAbiItem.Component(type = "uint256[2]", name = "ids"),
                ),
            )
        }
    }

    context("errors name the file, struct and field") {
        test("unknown type reference") {
            val message = parseError("""{"Fill":[{"name":"order","type":"Order"}]}""")

            message shouldContain source
            message shouldContain "EIP-712 type 'Fill', field 'order': unknown type 'Order'"
        }

        test("unknown type inside an array") {
            parseError("""{"Fill":[{"name":"orders","type":"Order[2]"}]}""") shouldContain
                "EIP-712 type 'Fill', field 'orders': unknown type 'Order[2]'"
        }

        test("reference to the skipped EIP712Domain") {
            parseError(
                """{"EIP712Domain":[{"name":"name","type":"string"}],"Fill":[{"name":"domain","type":"EIP712Domain"}]}""",
            ) shouldContain "unknown type 'EIP712Domain' (EIP712Domain is not generated)"
        }

        withData(
            nameFn = { "rejects non-canonical or non-EIP-712 type '$it'" },
            "uint",
            "int",
            "byte",
            "uint7",
            "bytes33",
            "(uint256,address)",
            "tuple",
            "function",
            "uint256[0]",
            "uint256[",
            "uint256[a]",
        ) { type ->
            parseError("""{"Order":[{"name":"value","type":"$type"}]}""") shouldContain
                "EIP-712 type 'Order', field 'value'"
        }

        withData(
            nameFn = { "rejects malformed JSON: $it" },
            """{"Order":[{"name":"maker","type":"address"}""",
            """{"Order":[{"name":"maker" "type":"address"}]}""",
            "",
            "not json",
        ) { json ->
            val message = parseError(json)
            message shouldContain source
            message shouldContain "malformed JSON"
        }

        test("top level is not an object") {
            parseError("""[{"name":"maker","type":"address"}]""") shouldContain "expected a JSON object"
        }

        test("type definition is not an array") {
            parseError("""{"Order":{"name":"maker","type":"address"}}""") shouldContain
                "EIP-712 type 'Order': expected an array of {name, type} fields"
        }

        test("field without a type") {
            parseError("""{"Order":[{"name":"maker"}]}""") shouldContain
                "EIP-712 type 'Order': field #0 must be an object with string 'name' and 'type'"
        }

        test("type without fields") {
            parseError("""{"Order":[]}""") shouldContain "EIP-712 type 'Order': has no fields"
        }

        test("duplicate field name") {
            parseError("""{"Order":[{"name":"a","type":"bool"},{"name":"a","type":"bool"}]}""") shouldContain
                "EIP-712 type 'Order', field 'a': duplicate field name"
        }

        test("invalid type name") {
            parseError("""{"Bad-Name":[{"name":"a","type":"bool"}]}""") shouldContain
                "EIP-712 type 'Bad-Name': type name is not a valid identifier"
        }

        test("invalid field name") {
            parseError("""{"Order":[{"name":"a b","type":"bool"}]}""") shouldContain
                "EIP-712 type 'Order', field 'a b': field name is not a valid identifier"
        }

        test("self-referencing type") {
            parseError("""{"Node":[{"name":"next","type":"Node"}]}""") shouldContain
                "EIP-712 type 'Node' is cyclic (Node -> Node)"
        }

        test("cycle through arrays of several types") {
            parseError(
                """
                {
                  "Tree": [{"name":"root","type":"Branch"}],
                  "Branch": [{"name":"leaves","type":"Leaf[]"}],
                  "Leaf": [{"name":"children","type":"Branch[2]"}]
                }
                """,
            ) shouldContain "is cyclic (Branch -> Leaf -> Branch)"
        }
    }

    context("build") {
        val outputDir = Files.createTempDirectory("abigen-eip712").toFile()
        afterSpec { outputDir.deleteRecursively() }

        test("writes the wrapper object to the package directory and returns its canonical name") {
            val types = parse("""{"Order":[{"name":"maker","type":"address"}]}""")

            val name = EIP712TypesBuilder("Orders", "io.ethers.eip712.test", outputDir, types).build()

            name shouldBe "io.ethers.eip712.test.Orders"
            val generated = File(outputDir, "io/ethers/eip712/test/Orders.kt").readText()
            generated shouldContain "public object Orders"
            generated shouldContain "public data class Order("
        }

        test("rejects a wrapper name that is not a valid class name") {
            val types = parse("""{"Order":[{"name":"maker","type":"address"}]}""")

            shouldThrow<IllegalArgumentException> {
                EIP712TypesBuilder("polymarket-orders", "io.ethers.eip712.test", outputDir, types).build()
            }.message shouldContain "'polymarket-orders' is not a valid Kotlin class name"
        }
    }
})
