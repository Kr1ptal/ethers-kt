package io.ethers.abigen

import com.squareup.kotlinpoet.ClassName
import io.ethers.abi.AbiEvent
import io.ethers.abi.AbiType
import javax.lang.model.SourceVersion

/**
 * Maps JSON-ABI [JsonAbiItem.Component]s to [AbiTypeParameter]s, collecting the structs they reference as classes
 * nested in [ownerName] of [packageName], and hands out the unique nested class names they share with other generated types.
 *
 * Shared by [AbiContractBuilder], whose structs come from contract ABIs, and [EIP712TypesBuilder], which translates
 * EIP-712 type definitions to the same components, so both emit identical struct classes.
 *
 * Classes whose name is in [reservedClassNames] are renamed, like those named after a Java keyword.
 * */
internal class AbiStructRegistry(
    private val packageName: String,
    private val ownerName: String,
    private val reservedClassNames: Set<String> = emptySet(),
) {
    private val uniqueClassNames = HashSet(reservedClassNames)
    private val structs = HashMap<String, AbiTypeParameter.Struct>()

    /**
     * All structs collected so far, keyed by their unique nested class name.
     * */
    val collectedStructs: Collection<AbiTypeParameter.Struct>
        get() = structs.values

    fun toAbiTypeParameters(components: List<JsonAbiItem.Component>): List<AbiTypeParameter> {
        return components.map {
            when {
                it.type.startsWith("tuple") -> {
                    if (it.indexed) {
                        return@map AbiTypeParameter.fromAbiType(
                            AbiEvent.NON_VALUE_INDEXED_TYPE,
                            it.name,
                            true,
                        )
                    }

                    var suffix = it.type.substringAfter("tuple")
                    val structName = it.internalType!!
                        .removePrefix("struct ")
                        .split(".")
                        .last()
                        .substringBefore("[")

                    var normalizedName = structName
                    if (isReservedJavaName(normalizedName) || normalizedName in reservedClassNames) {
                        normalizedName = "${normalizedName}Struct"
                    }

                    val struct = AbiTypeParameter.Struct(
                        it.name,
                        structName,
                        // package-qualified, so KotlinPoet can fully qualify a reference that a nested class of
                        // the same name as the owner would shadow, such as `Mail.Mail` referencing `Mail.Person`
                        ClassName(packageName, ownerName, normalizedName),
                        toAbiTypeParameters(it.components),
                        false,
                    ).toUniqueStruct()

                    var abiType: AbiType<*> = struct.abiType
                    var ret: AbiTypeParameter = struct

                    // if tuple has a suffix, it's an array
                    while (suffix.isNotBlank()) {
                        val arraySize = suffix.substringAfter("[").substringBefore("]").toIntOrNull()
                        suffix = suffix.substringAfter(']')

                        abiType = if (arraySize != null) {
                            AbiType.FixedArray(arraySize, abiType)
                        } else {
                            AbiType.Array(abiType)
                        }

                        ret = AbiTypeParameter.Collection(
                            it.name,
                            abiType,
                            ret,
                            false,
                        )
                    }

                    return@map ret
                }

                else -> {
                    val type = AbiType.parseType(it.type)
                    if (it.indexed) {
                        return@map AbiTypeParameter.fromAbiType(
                            AbiEvent.getTopicAbiType(type),
                            it.name,
                            true,
                        )
                    }

                    return@map AbiTypeParameter.fromAbiType(
                        type,
                        it.name,
                        false,
                    )
                }
            }
        }
    }

    private fun AbiTypeParameter.Struct.toUniqueStruct(): AbiTypeParameter.Struct {
        val name = this.className.simpleName
        val existing = structs[name]
        if (existing == null) {
            structs[name] = this
            uniqueClassNames.add(name)
            return this
        }

        // same abi, can be reused
        if (existing.abiType == this.abiType) {
            // copy properties of original struct (param name and indexed flag)
            return existing.copy(name = this.name, indexed = this.indexed)
        }

        val uniqueName = getNextUniqueName(name)
        val uniqueClassName = ClassName(
            this.className.packageName,
            // get only the non-struct-name qualifiers, if any
            *this.className.simpleNames.dropLast(1).toTypedArray(),
            uniqueName,
        )
        val ret = this.copy(className = uniqueClassName)
        structs[uniqueName] = ret
        return ret
    }

    /**
     * Create unique, non-java-keyword name from [baseName] by appending a number to it. If [baseName] is already unique,
     * it is returned. Uniqueness is determined by checking if [uniqueClassNames] contains a name. Each new unique name
     * is added to this set.
     * */
    fun getNextUniqueName(baseName: String): String {
        if (!isReservedJavaName(baseName) && uniqueClassNames.add(baseName)) {
            return baseName
        }

        var uniqueName: String? = null
        for (i in 1..100) {
            uniqueName = "${baseName}_$i"

            if (uniqueClassNames.add(uniqueName)) {
                break
            }
        }

        if (uniqueName == null) {
            throw IllegalStateException("Could not create unique name for $baseName")
        }

        return uniqueName
    }
}

/**
 * Checks if [name] is a reserved java keyword or identifier. Manually include "var" since it's missing in the
 * current version of [SourceVersion] (Temurin JDK 11).
 * */
internal fun isReservedJavaName(name: String): Boolean {
    if (name == "var") {
        return true
    }
    if (!SourceVersion.isName(name)) {
        return true
    }

    return false
}
