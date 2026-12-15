package io.ethers.abigen

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.asClassName
import io.ethers.abi.AbiType
import io.ethers.abi.ContractStruct
import io.ethers.abi.StructFactory

private val ABI_TYPE_SIMPLE_NAME = AbiType::class.java.simpleName

/**
 * Members of [ContractStruct] that a struct field must not shadow: `tuple` and `abiType`. A clashing field's
 * property is prefixed with `_`, while the ABI field name stays the original one.
 * */
private val RESERVED_STRUCT_FIELD_NAMES = setOf(ContractStruct::tuple.name, ContractStruct::abiType.name)

sealed interface AbiTypeParameter {
    val name: String
    val apiType: TypeName

    val abiType: AbiType<*>
    val originalType: String
    val abiTypeInitializer: String
    val indexed: Boolean

    data class Value(
        override val name: String,
        override val abiType: AbiType<*>,
        override val indexed: Boolean,
    ) : AbiTypeParameter {
        override val apiType: TypeName = abiType.classType.asApiClassName()
        override val originalType: String = abiType.abiType
        override val abiTypeInitializer: String

        init {
            when (abiType) {
                is AbiType.FixedArray<*>, is AbiType.Array<*>, is AbiType.Tuple -> {
                    throw IllegalArgumentException("AbiType.${javaClass.simpleName} is not a value type")
                }

                else -> {}
            }

            val simpleName = abiType::class.java.simpleName
            this.abiTypeInitializer = "$ABI_TYPE_SIMPLE_NAME." + when (abiType) {
                AbiType.Address, AbiType.Bool, AbiType.Bytes, AbiType.String -> simpleName
                is AbiType.FixedBytes -> "$simpleName(${abiType.length})"
                is AbiType.Int -> "$simpleName(${abiType.bitSize})"
                is AbiType.UInt -> "$simpleName(${abiType.bitSize})"
            }
        }
    }

    data class Struct(
        override val name: String,
        val structName: String,
        val className: ClassName,
        val fields: List<AbiTypeParameter>,
        override val indexed: Boolean,
    ) : AbiTypeParameter {
        override val apiType: TypeName = className
        override val originalType: String
            get() = structName

        // this can be raw Tuple, the correct one is created when generating the initializer
        override val abiType: AbiType.Tuple<*> = AbiType.Tuple(fields.map { it.abiType })

        // Reference the StructFactory.abi property instead of redefining the ABI type
        override val abiTypeInitializer =
            "${className.simpleName}.${StructFactory<*>::abi.name}"

        // Generate AbiStruct field initializers
        private fun getFieldAbiInitializers(): String {
            return fields.joinToString(",\n") {
                "AbiType.Struct.Field(\"${it.name}\", ${it.abiTypeInitializer})"
            }
        }

        /**
         * The struct class, with a JSON form of serial name [jsonSerialName] unless that is null.
         * */
        fun toAbiStructClass(
            kdocTitle: String = "Contract struct",
            jsonSerialName: String? = null,
        ): TypeSpec = CodeFactory.createClass(
            className,
            fields,
            KModifier.DATA,
            reservedFieldNames = RESERVED_STRUCT_FIELD_NAMES,
        ) { builder, constructor ->
            builder.addSuperinterface(ContractStruct::class)

            builder.addKdoc(
                CodeBlock.builder()
                    .add("$kdocTitle\n\n")
                    .add("Signature:\n")
                    .add("```solidity\n")
                    .add("    struct $structName {\n        ")
                    .add(fields.toCanonicalSignature().replace(", ", ";\n        ") + ";\n")
                    .add("    }\n")
                    .add("```\n")
                    .build(),
            )

            // all parameters are named - struct field cannot have an empty name. Referenced via `%N`, so a field
            // named after a Kotlin keyword is escaped the same way as its constructor parameter.
            val params = constructor.parameters
            val tupleInitializer = CodeBlock.of("listOf(${params.joinToString(", ") { "%N" }})", *params.toTypedArray())
            val fromTupleReader = "return %T(" + fields.indices.joinToString(", ") { "data[$it] as %L" } + ")"

            // the class may have been renamed (a reserved name, or a clash with another struct), but the ABI struct
            // name must stay the original one, since EIP-712 hashes it into the type hash
            val structInitializer = if (className.simpleName == structName) {
                CodeBlock.of("%T(%T::class, ::fromTuple, %L)", AbiType.Struct::class, className, getFieldAbiInitializers())
            } else {
                CodeBlock.of(
                    "%T(%T::class, %S, ::fromTuple, %L)",
                    AbiType.Struct::class,
                    className,
                    structName,
                    getFieldAbiInitializers(),
                )
            }

            val tupleProperty =
                PropertySpec.builder(ContractStruct::tuple.name, List::class.parameterizedBy(Any::class))
                    .addModifiers(KModifier.OVERRIDE)
                    .initializer(tupleInitializer)
                    .build()

            val abiProperty = PropertySpec.builder(
                ContractStruct::abiType.name,
                AbiType.Struct::class.asClassName().parameterizedBy(className),
            )
                .addModifiers(KModifier.OVERRIDE)
                .getter(FunSpec.getterBuilder().addCode("return ${StructFactory<*>::abi.name}").build())
                .build()

            val companion = TypeSpec.companionObjectBuilder()
                .addSuperinterface(StructFactory::class.asClassName().parameterizedBy(className))
                .addProperty(
                    PropertySpec.builder(
                        StructFactory<*>::abi.name,
                        AbiType.Struct::class.asClassName().parameterizedBy(className),
                    )
                        .addModifiers(KModifier.OVERRIDE)
                        .addAnnotation(JvmStatic::class)
                        .initializer(structInitializer)
                        .build(),
                )
                .addFunction(
                    FunSpec.builder(StructFactory<*>::fromTuple.name)
                        .addAnnotation(JvmStatic::class)
                        .addModifiers(KModifier.OVERRIDE)
                        .addParameter(
                            "data",
                            List::class.asClassName().parameterizedBy(Any::class.asClassName()),
                        )
                        .returns(className)
                        .addStatement(
                            fromTupleReader,
                            className,
                            *fields.map { it.apiType }.toTypedArray(),
                        )
                        .build(),
                )
                .build()

            builder.addProperty(tupleProperty)
            builder.addProperty(abiProperty)
            builder.addType(companion)

            jsonSerialName?.let { JsonFormFactory.addStructJsonForm(builder, className, it) }
        }
    }

    data class Collection(
        override val name: String,
        override val abiType: AbiType<*>,
        val element: AbiTypeParameter,
        override val indexed: Boolean,
    ) : AbiTypeParameter {
        override val apiType: TypeName = List::class.asClassName().parameterizedBy(element.apiType)
        override val abiTypeInitializer: String
        override val originalType: String

        init {
            if (abiType !is AbiType.Array<*> && abiType !is AbiType.FixedArray<*>) {
                throw IllegalArgumentException("AbiType.${javaClass.simpleName} is not a collection type")
            }

            val simpleName = abiType::class.java.simpleName
            this.abiTypeInitializer = "$ABI_TYPE_SIMPLE_NAME." + when (abiType) {
                is AbiType.Array<*> -> "$simpleName(${element.abiTypeInitializer})"
                is AbiType.FixedArray<*> -> "$simpleName(${abiType.length}, ${element.abiTypeInitializer})"
            }
            this.originalType = element.originalType + when (abiType) {
                is AbiType.Array<*> -> "[]"
                is AbiType.FixedArray<*> -> "[${abiType.length}]"
            }
        }
    }

    fun toParameterSpec(builder: FunSpec.Builder, reservedNames: Set<String> = emptySet()): ParameterSpec {
        var paramName = name
        if (paramName.isBlank()) {
            paramName = "arg${builder.parameters.size}"
        }
        if (reservedNames.contains(paramName)) {
            paramName = "_$paramName"
        }
        return ParameterSpec.builder(paramName, apiType).build()
    }

    companion object {
        fun fromAbiType(abiType: AbiType<*>, name: String, indexed: Boolean): AbiTypeParameter {
            return when (abiType) {
                is AbiType.Tuple<*> -> throw IllegalArgumentException("Tuple must be handled manually because we need its generated class name")
                is AbiType.Array<*> -> Collection(
                    name,
                    abiType,
                    fromAbiType(abiType.type, name, false),
                    indexed,
                )

                is AbiType.FixedArray<*> -> Collection(
                    name,
                    abiType,
                    fromAbiType(abiType.type, name, false),
                    indexed,
                )

                else -> Value(name, abiType, indexed)
            }
        }
    }
}

fun List<AbiTypeParameter>.toCanonicalSignature(): String {
    return joinToString(", ") {
        when {
            it.name.isBlank() -> it.originalType
            it.indexed -> "${it.originalType} indexed ${it.name}"
            else -> "${it.originalType} ${it.name}"
        }
    }
}
