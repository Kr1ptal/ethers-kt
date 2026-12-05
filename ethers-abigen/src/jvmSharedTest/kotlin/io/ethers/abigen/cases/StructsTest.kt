package io.ethers.abigen.cases

import io.ethers.abi.AbiType
import io.ethers.abi.ContractStruct
import io.ethers.abi.StructFactory
import io.ethers.abigen.AbigenCompiler
import io.ethers.abigen.ArgDescriptor
import io.ethers.abigen.ClassDescriptor
import io.ethers.abigen.getDeclaredStructs
import io.ethers.abigen.nestedClass
import io.ethers.abigen.parametrizedBy
import io.ethers.abigen.typedNestedClass
import io.ethers.core.types.Bytes
import io.github.artificialpb.bignum.BigInteger
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlin.reflect.full.companionObjectInstance
import kotlin.reflect.full.primaryConstructor

class StructsTest : FunSpec({
    context("abigen validation: Structs") {
        val clazz = AbigenCompiler.getContract("Structs")

        val (classes, descriptors) = clazz.getDeclaredStructs()

        test("all structs should have a factory") {
            classes.all { it.companionObjectInstance is StructFactory<*> } shouldBe true
        }

        test("all factories have correct abi signature") {
            val factories = classes.map { it.companionObjectInstance as StructFactory<*> }
            val simple = AbiType.Struct(
                clazz.typedNestedClass("Simple"),
                { throw kotlin.UnsupportedOperationException() },
                AbiType.Struct.Field("success", AbiType.Bool),
                AbiType.Struct.Field("data", AbiType.Bytes),
            )
            val complex = AbiType.Struct(
                clazz.typedNestedClass("Complex"),
                { throw kotlin.UnsupportedOperationException() },
                AbiType.Struct.Field("status", AbiType.Array(AbiType.Array(AbiType.Array(AbiType.UInt(256))))),
                AbiType.Struct.Field("msg", AbiType.FixedArray(3, AbiType.String)),
            )
            val nested = AbiType.Struct(
                clazz.typedNestedClass("Nested"),
                { throw kotlin.UnsupportedOperationException() },
                AbiType.Struct.Field("desc", AbiType.String),
                AbiType.Struct.Field("simple", simple),
                AbiType.Struct.Field("complex", complex),
            )
            // regression: a struct renamed because its Solidity name is reserved keeps the Solidity name in its ABI
            // type, which EIP-712 hashes into the type hash. It used to take the renamed class name.
            val classStruct = AbiType.Struct(
                clazz.typedNestedClass("classStruct"),
                "class",
                { throw kotlin.UnsupportedOperationException() },
                AbiType.Struct.Field("desc", AbiType.String),
            )
            val packageStruct = AbiType.Struct(
                clazz.typedNestedClass("packageStruct"),
                "package",
                { throw kotlin.UnsupportedOperationException() },
                AbiType.Struct.Field("desc", AbiType.String),
            )

            factories.map { it.abi } shouldContainExactlyInAnyOrder listOf(
                simple,
                complex,
                nested,
                classStruct,
                packageStruct,
            )
        }

        test("nested struct encodes/decodes correctly") {
            val nested = clazz.nestedClass("Nested")
            val simple = clazz.nestedClass("Simple")
            val complex = clazz.nestedClass("Complex")

            val desc = "hello"
            val simpleInstance = simple.primaryConstructor!!.call(true, Bytes("0x12345654123763afed"))
            val complexInstance = complex.primaryConstructor!!.call(
                listOf(listOf(listOf(BigInteger("1"), BigInteger("2")))),
                listOf("hello", "world", "evm"),
            )

            val instance = nested.primaryConstructor!!.call(desc, simpleInstance, complexInstance) as ContractStruct

            val expected = listOf(desc, simpleInstance, complexInstance)
            instance.tuple shouldBe expected

            val factory = nested.companionObjectInstance!! as StructFactory<*>
            factory.fromTuple(instance.tuple) shouldBe instance
            factory.fromTuple(expected) shouldBe instance
        }

        test("all structs are generated, with correct argument names and types") {
            descriptors shouldContainExactlyInAnyOrder listOf(
                ClassDescriptor(
                    "Simple",
                    listOf(
                        ArgDescriptor("success", Boolean::class),
                        ArgDescriptor("data", Bytes::class),
                    ),
                ),
                ClassDescriptor(
                    "Complex",
                    listOf(
                        ArgDescriptor(
                            "status",
                            List::class.parametrizedBy(
                                List::class.parametrizedBy(
                                    List::class.parametrizedBy(BigInteger::class),
                                ),
                            ),
                        ),
                        ArgDescriptor("msg", List::class.parametrizedBy(String::class)),
                    ),
                ),
                ClassDescriptor(
                    "Nested",
                    listOf(
                        ArgDescriptor("desc", String::class),
                        ArgDescriptor("simple", clazz.nestedClass("Simple")),
                        ArgDescriptor("complex", clazz.nestedClass("Complex")),
                    ),
                ),
                ClassDescriptor(
                    "classStruct",
                    listOf(ArgDescriptor("desc", String::class)),
                ),
                ClassDescriptor(
                    "packageStruct",
                    listOf(ArgDescriptor("desc", String::class)),
                ),
            )
        }
    }
})
