package io.ethers.abigen

import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.TypeSpec
import io.ethers.abi.AbiType
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * Generates Kotlin structs from EIP-712 typed-data type definitions: the `types` object of `eth_signTypedData_v4`,
 * as shipped by viem, ethers.js and most protocol SDKs.
 *
 * All types of one definition are nested in an `object` named [wrapperName], the way abigen nests ABI structs in their
 * contract class: `PolymarketOrders.json` defining `Order` generates `PolymarketOrders.Order`. Each type is translated
 * to the JSON-ABI component of the equivalent Solidity struct and goes through the same struct generator as
 * [AbiContractBuilder], so the generated classes are indistinguishable from ABI structs and work with
 * `EIP712TypedData.from`, `EIP712Codec` and `Signer.signTypedData`.
 *
 * Every type in [types] is generated, except `EIP712Domain`, which `io.ethers.abi.eip712.EIP712Domain` covers.
 *
 * With `kotlinxSerialization`, each struct also gets a JSON form, as in [AbiContractBuilder].
 *
 * Use [EIP712TypesBuilder.fromJson] to parse a typed-data document or a bare `types` object.
 *
 * IMPORTANT: This builder shares its output with [AbiContractBuilder], bump [AbiContractBuilder.OUTPUT_VERSION] when
 * modifying it.
 * */
class EIP712TypesBuilder(
    private val wrapperName: String,
    private val packageName: String,
    private val destination: File,
    private val types: EIP712Types,
    private val kotlinxSerialization: Boolean = false,
) {
    /**
     * Generates the wrapper object, writes it to the destination directory, and returns its canonical name (e.g.
     * `io.ethers.gen.PolymarketOrders`).
     * */
    fun build(): String {
        if (isReservedJavaName(wrapperName)) {
            throw IllegalArgumentException("${types.sourceName}: '$wrapperName' is not a valid Kotlin class name")
        }

        val registry = AbiStructRegistry(
            packageName,
            wrapperName,
            if (kotlinxSerialization) setOf(JSON_SERIALIZER) else emptySet(),
        )

        // all top-level types, in declaration order. Structs referenced by others resolve to the same classes,
        // since the registry deduplicates them by name and ABI type
        val structs = registry.toAbiTypeParameters(types.structNames.map { types.component(it) })
            .map { it as AbiTypeParameter.Struct }

        val wrapper = TypeSpec.objectBuilder(wrapperName)
            .addKdoc("EIP-712 typed-data structs: %L.", structs.joinToString { "[${it.className.simpleName}]" })
        structs.forEach {
            val jsonSerialName = if (kotlinxSerialization) it.className.canonicalName else null
            wrapper.addType(it.toAbiStructClass("EIP-712 struct", jsonSerialName))
        }

        FileSpec.builder(packageName, wrapperName)
            .indent("    ")
            .addAnnotation(
                AnnotationSpec.builder(Suppress::class)
                    .useSiteTarget(AnnotationSpec.UseSiteTarget.FILE)
                    .addMember(
                        "%S, %S, %S, %S, %S",
                        "UNCHECKED_CAST",
                        "PropertyName",
                        "RedundantVisibilityModifier",
                        "RemoveRedundantQualifierName",
                        "unused",
                    )
                    .build(),
            )
            .addImport(AbiType::class.java.packageName, AbiType::class.java.simpleName)
            .addType(wrapper.build())
            .build()
            .writeTo(destination)

        return "$packageName.$wrapperName"
    }

    companion object {
        /**
         * Parses an EIP-712 typed-data document (`types`, and optionally `primaryType`, `domain` and `message`, which
         * are ignored) or a bare `types` object. [sourceName] identifies the input in error messages, e.g. its path.
         *
         * @throws IllegalArgumentException if the JSON is malformed or the types are invalid, naming [sourceName] and
         * the offending struct and field.
         * */
        @JvmStatic
        fun fromJson(json: String, sourceName: String): EIP712Types {
            val root = try {
                Json.parseToJsonElement(json)
            } catch (e: SerializationException) {
                throw IllegalArgumentException("$sourceName: malformed JSON: ${e.message}", e)
            }

            if (root !is JsonObject) {
                throw IllegalArgumentException("$sourceName: expected a JSON object with EIP-712 types")
            }

            // a type definition is an array, so a `types` key holding an object can only be a typed-data document
            val typesObject = root["types"] as? JsonObject ?: root
            val fields = LinkedHashMap<String, List<EIP712Types.Field>>()
            for ((structName, definition) in typesObject) {
                if (structName == EIP712_DOMAIN) continue

                fields[structName] = parseStruct(sourceName, structName, definition)
            }

            return EIP712Types(sourceName, fields)
        }

        private fun parseStruct(sourceName: String, structName: String, definition: JsonElement): List<EIP712Types.Field> {
            val location = "$sourceName: EIP-712 type '$structName'"
            if (!IDENTIFIER.matches(structName)) {
                throw IllegalArgumentException("$location: type name is not a valid identifier")
            }
            if (definition !is JsonArray) {
                throw IllegalArgumentException("$location: expected an array of {name, type} fields")
            }
            if (definition.isEmpty()) {
                throw IllegalArgumentException("$location: has no fields")
            }

            val names = HashSet<String>()
            return definition.mapIndexed { index, element ->
                val name = element.stringField("name")
                val type = element.stringField("type")
                if (name == null || type == null) {
                    throw IllegalArgumentException("$location: field #$index must be an object with string 'name' and 'type'")
                }
                if (!IDENTIFIER.matches(name)) {
                    throw IllegalArgumentException("$location, field '$name': field name is not a valid identifier")
                }
                if (!names.add(name)) {
                    throw IllegalArgumentException("$location, field '$name': duplicate field name")
                }

                EIP712Types.Field(name, type)
            }
        }

        private fun JsonElement.stringField(key: String): String? {
            val value = (this as? JsonObject)?.get(key) as? JsonPrimitive ?: return null
            return if (value.isString) value.content else null
        }

        private const val EIP712_DOMAIN = "EIP712Domain"

        // EIP-712 struct and member names; `$` is left out, since generated code embeds them in string literals
        private val IDENTIFIER = Regex("[A-Za-z_][A-Za-z0-9_]*")
    }
}

/**
 * EIP-712 struct definitions read from [sourceName], keyed by type name in declaration order. Construct with
 * [EIP712TypesBuilder.fromJson].
 * */
class EIP712Types internal constructor(
    val sourceName: String,
    private val structs: Map<String, List<Field>>,
) {
    data class Field(val name: String, val type: String)

    /**
     * The names of all defined types, in declaration order.
     * */
    val structNames: Set<String>
        get() = structs.keys

    init {
        // resolve every type eagerly, so an invalid definition fails here rather than mid-generation
        structs.keys.forEach { component(it) }
    }

    /**
     * The JSON-ABI component of the Solidity struct equivalent to [structName], with referenced structs resolved
     * recursively, as abigen sees struct parameters in a contract ABI.
     * */
    internal fun component(structName: String): JsonAbiItem.Component {
        return structComponent(structName, "", "", ArrayList())
    }

    private fun structComponent(
        structName: String,
        fieldName: String,
        arraySuffix: String,
        path: MutableList<String>,
    ): JsonAbiItem.Component {
        if (structName in path) {
            val cycle = (path.subList(path.indexOf(structName), path.size) + structName).joinToString(" -> ")
            throw IllegalArgumentException(
                "$sourceName: EIP-712 type '$structName' is cyclic ($cycle), which cannot be ABI-encoded",
            )
        }

        path.add(structName)
        val components = structs.getValue(structName).map { fieldComponent(structName, it, path) }
        path.removeAt(path.size - 1)

        return JsonAbiItem.Component(
            type = "tuple$arraySuffix",
            internalType = "struct $structName$arraySuffix",
            name = fieldName,
            components = components,
        )
    }

    private fun fieldComponent(structName: String, field: Field, path: MutableList<String>): JsonAbiItem.Component {
        val location = "$sourceName: EIP-712 type '$structName', field '${field.name}'"
        val baseType = field.type.substringBefore('[')
        val arraySuffix = field.type.substring(baseType.length)
        if (!ARRAY_SUFFIX.matches(arraySuffix)) {
            throw IllegalArgumentException("$location: invalid array type '${field.type}'")
        }

        if (baseType in structs) {
            return structComponent(baseType, field.name, arraySuffix, path)
        }

        val abiType = try {
            AbiType.parseType(field.type)
        } catch (e: Exception) {
            null
        }

        // only canonical atomic types: the type hash is computed from the declared name, so an alias such as `uint`
        // would hash differently than the canonical name the generated struct reports
        if (abiType == null || abiType.abiType != field.type || abiType.isTupleLike()) {
            val reason = if (baseType == "EIP712Domain") " (EIP712Domain is not generated)" else ""
            throw IllegalArgumentException("$location: unknown type '${field.type}'$reason")
        }

        return JsonAbiItem.Component(type = field.type, name = field.name)
    }

    private fun AbiType<*>.isTupleLike(): Boolean = when (this) {
        is AbiType.Tuple<*> -> true
        is AbiType.Array<*> -> type.isTupleLike()
        is AbiType.FixedArray<*> -> type.isTupleLike()
        else -> false
    }

    private companion object {
        private val ARRAY_SUFFIX = Regex("(\\[[1-9][0-9]*]|\\[])*")
    }
}
