package io.ethers.abi.eip712

import com.ditchoom.buffer.BufferFactory
import com.ditchoom.buffer.Default
import com.ditchoom.buffer.PlatformBuffer
import io.ethers.abi.AbiCodec
import io.ethers.abi.AbiType
import io.ethers.abi.ContractStruct
import io.ethers.core.types.Address
import io.ethers.core.types.Bytes
import io.ethers.crypto.Hashing
import io.github.artificialpb.bignum.BigInteger
import org.kotlincrypto.hash.sha3.Keccak256
import kotlin.jvm.JvmOverloads

object EIP712Codec {
    /**
     * Converts a [ContractStruct] to an EIP712 message map.
     *
     * This function transforms a ContractStruct's tuple data into a nested Map<String, Any>
     * structure suitable for EIP712 typed data. It maps field names from the struct's ABI definition
     * to their corresponding values, recursively handling nested structs and arrays.
     *
     * @return Map where keys are field names and values are properly converted field values
     */
    fun toMessage(struct: ContractStruct): Map<String, Any> {
        val tuple = struct.tuple
        val abiType = struct.abiType
        val ret = HashMap<String, Any>(tuple.size, 1.0f)
        for (i in 0 until tuple.size) {
            val value = tuple[i]
            val field = abiType.fields[i]
            ret[field.name] = toMessageRecursive(value, field.type)
        }
        return ret
    }

    /**
     * Recursively converts a value based on its ABI type for EIP712 message representation.
     *
     * @param value The value to convert
     * @param abiType The ABI type definition for the value
     * @return Converted value suitable for EIP712 message map
     */
    private fun toMessageRecursive(value: Any, abiType: AbiType<*>): Any {
        return when (abiType) {
            is AbiType.Struct<*> -> toMessage(value as ContractStruct)
            is AbiType.Array<*> -> (value as List<*>).map { toMessageRecursive(it!!, abiType.type) }
            is AbiType.FixedArray<*> -> (value as List<*>).map { toMessageRecursive(it!!, abiType.type) }
            else -> value.toString()
        }
    }

    /**
     * Converts a [ContractStruct] to an EIP712 type definitions map.
     *
     * This function extracts all struct types used by the given ContractStruct and converts them
     * into the EIP712 types format required for typed data signing. It recursively processes
     * nested structs and arrays to build a complete type map.
     *
     * The map is cached on the struct type, see [AbiType.Struct.eip712TypeMap].
     *
     * @param struct The ContractStruct to convert
     * @return Map where keys are struct type names and values are lists of field definitions
     */
    fun toTypeMap(struct: ContractStruct): Map<String, List<EIP712Field>> {
        return struct.abiType.eip712TypeMap
    }

    /**
     * Recursively builds an EIP712 type definitions map from an ABI type.
     *
     * This function processes ABI types and extracts all struct definitions needed for EIP712
     * typed data signing. It handles arrays, nested structs, and primitive types, building
     * a complete map of type names to their field definitions.
     *
     * @param abi The ABI type to process
     * @param typeMap Mutable map to accumulate type definitions (for recursive calls)
     * @return Complete map of type names to field definitions
     */
    @JvmOverloads
    fun toTypeMap(
        abi: AbiType<*>,
        typeMap: MutableMap<String, List<EIP712Field>> = HashMap(),
    ): Map<String, List<EIP712Field>> {
        return when (abi) {
            is AbiType.Array<*> -> toTypeMap(abi.type, typeMap)
            is AbiType.FixedArray<*> -> toTypeMap(abi.type, typeMap)
            is AbiType.Struct<*> -> {
                typeMap[abi.name] = abi.fields.map { EIP712Field(it.name, it.type.getEIP712TypeDef()) }
                abi.fields.forEach { toTypeMap(it.type, typeMap) }

                typeMap
            }

            else -> typeMap
        }
    }

    /**
     * Generates the EIP712 type hash for a ContractStruct.
     *
     * The type hash is the keccak256 hash of the encoded type string according to EIP712.
     * This hash is used as the first 32 bytes when computing struct hashes.
     *
     * @param struct The ContractStruct to generate type hash for
     * @return 32-byte keccak256 hash of the encoded type string
     */
    fun typeHash(struct: ContractStruct): ByteArray {
        return typeHash(struct.abiType)
    }

    /**
     * Generates the EIP712 type hash for an ABI struct type.
     *
     * The type hash is computed as keccak256(encodeType(primaryType, types)) according to EIP712.
     * This hash serves as the type identifier in struct hash calculations.
     *
     * @param abi The ABI struct type to generate type hash for
     * @return 32-byte keccak256 hash of the encoded type string
     */
    fun typeHash(abi: AbiType.Struct<*>): ByteArray {
        // copy, so callers can't corrupt the cached hash
        return abi.eip712TypeHash.toByteArray()
    }

    /**
     * Encodes only the root struct type definition without dependent types.
     *
     * This function generates the EIP712 type string for a single struct without including
     * definitions of any dependent struct types. The format is:
     * TypeName(field1Type field1Name,field2Type field2Name,...)
     *
     * @param abi The struct ABI type to encode
     * @return The root type definition string
     */
    fun encodeRootType(abi: AbiType.Struct<*>): String = buildString {
        append(abi.name)
        append('(')

        for (i in 0 until abi.fields.size) {
            if (i > 0) append(',')
            val field = abi.fields[i]
            append(field.type.getEIP712TypeDef()).append(' ').append(field.name)
        }

        append(')')
    }

    /**
     * Encodes the type definitions for EIP712 signing from a ContractStruct.
     *
     * This function generates the complete EIP712 type string including the primary type
     * and all dependent types, sorted alphabetically. The format follows EIP712 specification:
     * PrimaryType(field1Type field1Name,...)DependentType1(...)DependentType2(...)
     *
     * @param struct The ContractStruct to encode
     * @return The complete encoded type string
     */
    fun encodeType(struct: ContractStruct): String {
        return encodeType(struct.abiType)
    }

    /**
     * Encodes the type definitions for EIP712 signing from an ABI struct type.
     *
     * This function generates the complete EIP712 type string according to the specification.
     * The primary type appears first, followed by all dependent types in alphabetical order.
     * This ensures consistent type hash generation across implementations.
     *
     * @param abi The ABI struct type to encode
     * @param builder Optional StringBuilder for efficient string building
     * @return The complete encoded type string
     */
    @JvmOverloads
    fun encodeType(abi: AbiType.Struct<*>, builder: StringBuilder = StringBuilder()): String {
        val components = collectComponents(abi)

        // remove the root type so it's always first
        components.remove(abi.eip712RootType)

        // add the root type first
        builder.append(abi.eip712RootType)

        // EIP-712 requires the referenced struct types in ascending order. Sorting happens here rather than in the
        // accumulator because kotlin has no sorted set in common code.
        for (component in components.sorted()) {
            builder.append(component)
        }

        return builder.toString()
    }

    /**
     * Encodes the type definitions for EIP712 signing from EIP712TypedData fields.
     *
     * This function generates the complete EIP712 type string from explicit primary type
     * and types map. The primary type appears first, followed by all dependent types
     * in alphabetical order according to EIP712 specification.
     *
     * @param primaryType The name of the primary type
     * @param types Map of type names to their field definitions
     * @param builder Optional StringBuilder to append to
     * @return The encoded type string with primary type first, followed by sorted dependencies
     */
    @JvmOverloads
    fun encodeType(
        primaryType: String,
        types: Map<String, List<EIP712Field>>,
        builder: StringBuilder = StringBuilder(),
    ): String {
        return encodeType(primaryType, types, builder, HashMap())
    }

    /**
     * [encodeType], caching each type's root type string in [rootTypes] by type name, so it's built once even when
     * the type is referenced from several places, or when encoding several types with the same cache.
     * */
    private fun encodeType(
        primaryType: String,
        types: Map<String, List<EIP712Field>>,
        builder: StringBuilder,
        rootTypes: MutableMap<String, String>,
    ): String {
        // throws if the primary type or any referenced type is missing, so the primary root type is now cached
        val components = collectComponents(primaryType, types, rootTypes)
        val primaryEip712Type = rootTypes.getValue(primaryType)

        // remove the root type so it's always first
        components.remove(primaryEip712Type)

        var length = builder.length + primaryEip712Type.length
        for (component in components) {
            length += component.length
        }
        builder.ensureCapacity(length)

        builder.append(primaryEip712Type)

        // Add all dependent types in ascending order (excluding primary). Sorting happens here rather than in the
        // accumulator because kotlin has no sorted set in common code.
        for (component in components.sorted()) {
            builder.append(component)
        }

        return builder.toString()
    }

    /**
     * Hashes a ContractStruct according to EIP712 specification.
     *
     * The struct hash is computed as keccak256(typeHash || encodeData(struct))
     * where typeHash is the hash of the encoded type string and encodeData
     * encodes each field value according to its type.
     *
     * @param struct The ContractStruct to hash
     * @return 32-byte keccak256 hash of the struct
     */
    fun hashStruct(struct: ContractStruct): ByteArray {
        return hashStruct(struct.abiType, struct.tuple)
    }

    /**
     * Hashes a struct using ABI type definition and tuple data.
     *
     * This function implements the EIP712 struct hashing algorithm:
     * hashStruct(s) = keccak256(typeHash || encodeData(s))
     * where typeHash identifies the struct type and encodeData encodes field values.
     *
     * @param abi The ABI struct type definition
     * @param tuple The struct field values in order
     * @return 32-byte keccak256 hash of the struct
     */
    fun hashStruct(abi: AbiType.Struct<*>, tuple: List<Any>): ByteArray {
        val ret = ByteArray(AbiCodec.WORD_SIZE_BYTES)
        hashStructInto(Keccak256(), abi, tuple, ret, 0)
        return ret
    }

    /**
     * Hash the struct into [dest] at [destOffset].
     *
     * A single [keccak] instance is reused for every hash in the struct tree. It is safe to share, because each use
     * is a complete update + digest with no nested hashing in between: nested values are hashed while the parent's
     * data words are being written, and the parent is hashed only once all of them are written.
     * */
    internal fun hashStructInto(
        keccak: Keccak256,
        abi: AbiType.Struct<*>,
        tuple: List<Any>,
        dest: ByteArray,
        destOffset: Int,
    ) {
        // typeHash + encoded data words
        val arr = ByteArray(AbiCodec.WORD_SIZE_BYTES * (1 + abi.fields.size))

        // typeHash, cached on the struct type
        abi.eip712TypeHash.asByteArray().copyInto(arr)

        val buff = BufferFactory.Default.wrap(arr)
        buff.position(AbiCodec.WORD_SIZE_BYTES)

        // encoded data words
        for (i in 0 until tuple.size) {
            encodeDataWord(keccak, buff, arr, tuple[i], abi.fields[i].type)
        }

        keccak.update(arr)
        keccak.digestInto(dest, destOffset)
    }

    /**
     * Hashes a struct using EIP712TypedData.
     *
     * @param typedData The EIP712 typed data containing types, primary type and message
     * @return The keccak256 hash of the struct
     */
    fun hashStruct(typedData: EIP712TypedData): ByteArray {
        val ret = ByteArray(AbiCodec.WORD_SIZE_BYTES)
        typedData.hashStructInto(Keccak256(), ret, 0)
        return ret
    }

    /**
     * Hashes a struct using the primary type, types map, and message data.
     *
     * @param primaryType The name of the struct type to hash
     * @param types Map of type definitions
     * @param message The struct data as a map of field names to values
     * @return The keccak256 hash of the struct
     */
    fun hashStruct(
        primaryType: String,
        types: Map<String, List<EIP712Field>>,
        message: Map<String, Any>,
    ): ByteArray {
        val ret = ByteArray(AbiCodec.WORD_SIZE_BYTES)
        hashStructInto(Keccak256(), primaryType, types, message, ret, 0)
        return ret
    }

    /**
     * Hash the map-based struct into [dest] at [destOffset], reusing [keccak] for every hash. See [hashStruct].
     * */
    internal fun hashStructInto(
        keccak: Keccak256,
        primaryType: String,
        types: Map<String, List<EIP712Field>>,
        message: Map<String, Any>,
        dest: ByteArray,
        destOffset: Int,
    ) {
        TypedDataHasher(types, keccak).hashStructInto(primaryType, message, dest, destOffset)
    }

    /**
     * Hashes structs of map-based typed data, where types are referenced by name.
     *
     * Each type's hash is computed once per hasher instead of once per struct value, which matters for arrays of
     * structs and types referenced from several fields. A single [keccak] instance is reused for every hash.
     * */
    private class TypedDataHasher(
        private val types: Map<String, List<EIP712Field>>,
        private val keccak: Keccak256,
    ) {
        private val typeHashes = HashMap<String, ByteArray>()
        private val rootTypes = HashMap<String, String>()

        private fun typeHash(type: String): ByteArray {
            return typeHashes.getOrPut(type) {
                keccak.digest(encodeType(type, types, StringBuilder(), rootTypes).encodeToByteArray())
            }
        }

        fun hashStructInto(primaryType: String, message: Map<String, Any>, dest: ByteArray, destOffset: Int) {
            // Get fields for the primary type
            val fields = types[primaryType]
                ?: throw IllegalArgumentException("Type '$primaryType' not found in types map")

            // Allocate buffer for typeHash + encoded data words
            val arr = ByteArray(AbiCodec.WORD_SIZE_BYTES * (1 + fields.size))
            typeHash(primaryType).copyInto(arr)

            val buff = BufferFactory.Default.wrap(arr)
            buff.position(AbiCodec.WORD_SIZE_BYTES)

            // Encode each field
            for (i in fields.indices) {
                val field = fields[i]
                val value = message[field.name]
                    ?: throw IllegalArgumentException("Field '${field.name}' not found in message")

                encodeDataWord(buff, arr, value, field.type)
            }

            keccak.update(arr)
            keccak.digestInto(dest, destOffset)
        }

        /**
         * Encodes a data word from a message value based on its field type string, writing it into [buff] at its
         * current position. [arr] is the array backing [buff].
         *
         * This function encodes field values for EIP712 struct hashing when working with
         * string-based type definitions (as used in EIP712TypedData). It handles type
         * conversion and validation for all EVM types including primitives, dynamic types,
         * arrays, and nested structs.
         *
         * @throws IllegalArgumentException for invalid values or unknown types
         */
        private fun encodeDataWord(buff: PlatformBuffer, arr: ByteArray, value: Any, fieldType: String) {
            // first, handle structs
            if (types.containsKey(fieldType)) {
                @Suppress("UNCHECKED_CAST")
                val structData = value as? Map<String, Any>
                    ?: throw IllegalArgumentException("Invalid struct value for type $fieldType: $value")

                val pos = buff.position()
                hashStructInto(fieldType, structData, arr, pos)
                buff.position(pos + AbiCodec.WORD_SIZE_BYTES)
                return
            }

            // second, handle arrays since they could have struct inner types
            val arrayStartIndex = fieldType.lastIndexOf('[')
            if (arrayStartIndex != -1) {
                val array = value as? List<*>
                    ?: throw IllegalArgumentException("Invalid array value: $value")

                val innerType = fieldType.substring(0, arrayStartIndex)

                // For arrays, hash the concatenated encoded elements
                val elements = ByteArray(array.size * AbiCodec.WORD_SIZE_BYTES)
                val elementsBuff = BufferFactory.Default.wrap(elements)
                for (i in 0 until array.size) {
                    encodeDataWord(elementsBuff, elements, array[i]!!, innerType)
                }

                writeHash(keccak, buff, arr, elements)
                return
            }

            // third, handle remaining primitive types
            when (val type = AbiType.PRIMITIVE_TYPES[fieldType]) {
                AbiType.Address -> AbiCodec.encodeTokenHead(buff, type, Address(value as String), 0)
                AbiType.Bool -> {
                    val bool = when (value as String) {
                        "true" -> true
                        "false" -> false
                        else -> throw IllegalArgumentException("Invalid value for type $type: '$value'")
                    }
                    AbiCodec.encodeTokenHead(buff, type, bool, 0)
                }

                is AbiType.FixedBytes -> AbiCodec.encodeTokenHead(buff, type, Bytes(value as String), 0)
                is AbiType.Int -> {
                    if (!writeSmallDecimal(buff, value as String, type.bitSize - 1)) {
                        AbiCodec.encodeTokenHead(buff, type, BigInteger(value), 0)
                    }
                }

                is AbiType.UInt -> {
                    if (!writeSmallDecimal(buff, value as String, type.bitSize)) {
                        AbiCodec.encodeTokenHead(buff, type, BigInteger(value), 0)
                    }
                }

                AbiType.Bytes -> writeHash(keccak, buff, arr, Bytes(value as String).asByteArray())
                AbiType.String -> writeHash(keccak, buff, arr, (value as String).encodeToByteArray())
                else -> throw IllegalArgumentException("Invalid type $fieldType: '$value'")
            }
        }
    }

    /**
     * Write [value], a non-negative decimal of at most 18 digits (so it fits a Long), as a word into [buff] at its
     * current position, without parsing it into a BigInteger. The word must be zeroed.
     *
     * @return false, having written nothing, if [value] is anything else, or doesn't fit into [maxBits]. The caller
     * then parses it as a BigInteger, which also reports the error for invalid values.
     * */
    private fun writeSmallDecimal(buff: PlatformBuffer, value: String, maxBits: Int): Boolean {
        if (value.isEmpty() || value.length > 18) return false

        var number = 0L
        for (i in value.indices) {
            val digit = value[i] - '0'
            if (digit !in 0..9) return false
            number = number * 10 + digit
        }

        if (Long.SIZE_BITS - number.countLeadingZeroBits() > maxBits) return false

        buff.position(buff.position() + AbiCodec.WORD_SIZE_BYTES - Long.SIZE_BYTES)
        buff.writeLong(number)
        return true
    }

    /**
     * Encodes a single data field for EIP712 struct hashing using ABI type definition, writing the 32-byte word
     * into [buff] at its current position. [arr] is the array backing [buff].
     *
     * This function encodes individual struct field values according to EIP712 specification.
     * Primitive types are ABI-encoded directly, while dynamic types (strings, bytes, arrays)
     * and nested structs are keccak256 hashed.
     * */
    private fun encodeDataWord(
        keccak: Keccak256,
        buff: PlatformBuffer,
        arr: ByteArray,
        value: Any,
        type: AbiType<*>,
    ) {
        when (type) {
            AbiType.Address,
            AbiType.Bool,
            is AbiType.Int,
            is AbiType.UInt,
            is AbiType.FixedBytes,
            -> AbiCodec.encodeTokenHead(buff, type, value, 0)

            is AbiType.Struct<*> -> {
                val struct = value as ContractStruct
                val pos = buff.position()
                hashStructInto(keccak, struct.abiType, struct.tuple, arr, pos)
                buff.position(pos + AbiCodec.WORD_SIZE_BYTES)
            }

            is AbiType.Tuple<*> -> throw IllegalArgumentException("Raw Tuple type not supported. Use AbiType.Struct")

            AbiType.Bytes -> writeHash(keccak, buff, arr, (value as Bytes).asByteArray())
            AbiType.String -> writeHash(keccak, buff, arr, (value as String).encodeToByteArray())
            is AbiType.Array<*> -> writeArrayHash(keccak, buff, arr, value as List<*>, type.type)
            is AbiType.FixedArray<*> -> writeArrayHash(keccak, buff, arr, value as List<*>, type.type)
        }
    }

    /**
     * Write the hash of concatenated encoded [array] elements into [buff] at its current position.
     * */
    private fun writeArrayHash(
        keccak: Keccak256,
        buff: PlatformBuffer,
        arr: ByteArray,
        array: List<*>,
        elementType: AbiType<*>,
    ) {
        val elements = ByteArray(array.size * AbiCodec.WORD_SIZE_BYTES)
        val elementsBuff = BufferFactory.Default.wrap(elements)
        for (i in 0 until array.size) {
            encodeDataWord(keccak, elementsBuff, elements, array[i] as Any, elementType)
        }

        writeHash(keccak, buff, arr, elements)
    }

    /**
     * Write the keccak256 hash of [data] into [buff] at its current position. [arr] is the array backing [buff].
     * */
    private fun writeHash(keccak: Keccak256, buff: PlatformBuffer, arr: ByteArray, data: ByteArray) {
        val pos = buff.position()
        keccak.update(data)
        keccak.digestInto(arr, pos)
        buff.position(pos + AbiCodec.WORD_SIZE_BYTES)
    }

    /**
     * Recursively collects all component types for EIP712 type encoding from ABI types.
     *
     * This function traverses the type hierarchy to find all struct dependencies,
     * ensuring they are included in the final type encoding. It maintains cycle
     * detection to prevent infinite recursion.
     *
     * @param type The ABI type to process
     * @param components Accumulator for component type strings; callers sort the result
     * @param visiting Set to track currently visiting types for cycle detection
     * @return Set of all component type strings, in unspecified order
     * @throws IllegalStateException if circular references are detected
     */
    private fun collectComponents(
        type: AbiType<*>,
        components: MutableSet<String> = mutableSetOf(),
        visiting: MutableSet<String> = mutableSetOf(),
    ): MutableSet<String> {
        return when (type) {
            is AbiType.Array<*> -> collectComponents(type.type, components, visiting)
            is AbiType.FixedArray<*> -> collectComponents(type.type, components, visiting)
            is AbiType.Struct<*> -> {
                // Check for cycles
                if (!visiting.add(type.name)) {
                    throw IllegalStateException("Circular references are not allowed: struct '${type.name}' references itself")
                }

                components.add(type.eip712RootType)

                for (field in type.fields) {
                    collectComponents(field.type, components, visiting)
                }

                // Remove from the visiting set after processing
                visiting.remove(type.name)

                components
            }

            else -> components
        }
    }

    /**
     * Gets all dependent types for a given primary type from the types map.
     *
     * This function recursively traverses the type definitions map to collect all
     * struct types that are dependencies of the primary type. It builds the complete
     * set of type strings needed for EIP712 type encoding, including cycle detection.
     *
     * @param primaryType The name of the primary struct type
     * @param types Map of type names to their field definitions
     * @param rootTypes Cache of root type strings by type name
     * @param components Accumulator for component type strings; callers sort the result
     * @param visiting Set to track currently visiting types for cycle detection
     * @return Set of all component type strings, in unspecified order
     * @throws IllegalArgumentException if a referenced type is not found
     * @throws IllegalStateException if circular references are detected
     */
    private fun collectComponents(
        primaryType: String,
        types: Map<String, List<EIP712Field>>,
        rootTypes: MutableMap<String, String>,
        components: MutableSet<String> = HashSet(),
        visiting: MutableSet<String> = HashSet(),
    ): MutableSet<String> {
        // Check for cycles
        if (!visiting.add(primaryType)) {
            throw IllegalStateException("Circular references are not allowed: struct '$primaryType' references itself")
        }

        // Get fields for this type
        val fields = types[primaryType]
            ?: throw IllegalArgumentException("Type '$primaryType' not found in types map")

        // Add the current type
        components.add(rootTypes.getOrPut(primaryType) { encodeRootType(primaryType, fields) })

        // Process each field
        for (field in fields) {
            val fieldType = field.type

            // Check if this is a custom type (struct) or array of a custom type
            when {
                // Array type: Type[] or Type[n]
                fieldType.endsWith(']') -> {
                    val baseType = fieldType.substringBefore('[')
                    val isPrimitiveType = AbiType.PRIMITIVE_TYPES.containsKey(baseType)

                    // If it's not a primitive type and not in types map, it's an error
                    if (!isPrimitiveType && !types.containsKey(baseType)) {
                        throw IllegalArgumentException("Type '$baseType' not found in types map")
                    }

                    if (types.containsKey(baseType)) {
                        collectComponents(baseType, types, rootTypes, components, visiting)
                    }
                }

                // Check if this is a known struct type
                !AbiType.PRIMITIVE_TYPES.containsKey(fieldType) -> {
                    if (!types.containsKey(fieldType)) {
                        throw IllegalArgumentException("Type '$fieldType' not found in types map")
                    }

                    collectComponents(fieldType, types, rootTypes, components, visiting)
                }
            }
        }

        // Remove from visiting set after processing
        visiting.remove(primaryType)

        return components
    }

    /**
     * Builds the EIP712 type string for a single struct type.
     *
     * This function generates the type definition string for a single struct type
     * following the EIP712 format: TypeName(field1Type field1Name,field2Type field2Name,...)
     * Field types and names are comma-separated within parentheses.
     *
     * @param typeName The name of the struct type
     * @param fields List of field definitions for the struct
     * @return The formatted type string for this struct
     */
    private fun encodeRootType(typeName: String, fields: List<EIP712Field>): String {
        var length = typeName.length + 2
        for (i in fields.indices) {
            val field = fields[i]
            length += field.type.length + field.name.length + 2
        }

        val builder = StringBuilder(length)
        builder.append(typeName)
        builder.append('(')

        for (i in fields.indices) {
            if (i > 0) builder.append(',')
            val field = fields[i]
            builder.append(field.type).append(' ').append(field.name)
        }

        builder.append(')')
        return builder.toString()
    }

    /**
     * Extension function to convert an AbiType to its EIP712 type definition string.
     *
     * This function converts ABI type instances to their corresponding EIP712 type strings
     * used in type definitions. It handles primitive types, arrays, structs, and validates
     * that tuples are not used (as they're not supported by EIP712).
     *
     * @return The EIP712 type definition string for this ABI type
     * @throws IllegalStateException if called on an unsupported Tuple type
     */
    private fun AbiType<*>.getEIP712TypeDef(): String {
        return when (this) {
            AbiType.Address,
            AbiType.Bool,
            AbiType.String,
            AbiType.Bytes,
            is AbiType.FixedBytes,
            is AbiType.Int,
            is AbiType.UInt,
            -> abiType

            is AbiType.Array<*> -> "${type.getEIP712TypeDef()}[]"
            is AbiType.FixedArray<*> -> "${type.getEIP712TypeDef()}[$length]"
            is AbiType.Struct<*> -> name
            is AbiType.Tuple<*> -> throw IllegalStateException("Can't convert $this to EIP712 type definition. Raw Tuples not supported by EIP712")
        }
    }
}
