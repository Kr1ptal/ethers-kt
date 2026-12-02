package io.ethers.abi

import io.ethers.abi.AbiType.Array
import io.ethers.abi.AbiType.Companion.PRIMITIVE_TYPES
import io.ethers.abi.AbiType.Companion.canonicalSignature
import io.ethers.abi.AbiType.FixedArray
import io.ethers.abi.AbiType.Tuple
import io.ethers.abi.eip712.EIP712Codec
import io.ethers.abi.eip712.EIP712Field
import io.ethers.abi.eip712.FinalRef
import io.ethers.core.types.Hash
import io.ethers.crypto.Hashing
import io.github.artificialpb.bignum.BigInteger
import kotlin.jvm.JvmName
import kotlin.jvm.JvmStatic
import kotlin.reflect.KClass

/**
 * Abi type definitions.
 *
 * See: [docs](https://docs.soliditylang.org/en/latest/abi-spec.html#types)
 * */
sealed interface AbiType<T : Any> {
    /**
     * Actual abi type name.
     * */
    val abiType: kotlin.String

    /**
     * Kotlin class type of this abi type.
     * */
    val classType: KClass<T>

    /**
     * Whether this type is dynamic or has a fixed size when encoded.
     * */
    val isDynamic: Boolean

    data object Address : AbiType<io.ethers.core.types.Address> {
        override val abiType: kotlin.String = "address"
        override val classType = io.ethers.core.types.Address::class
        override val isDynamic: Boolean = false
    }

    data class FixedBytes(val length: kotlin.Int) : AbiType<io.ethers.core.types.Bytes> {
        override val abiType: kotlin.String = "bytes$length"
        override val classType = io.ethers.core.types.Bytes::class
        override val isDynamic: Boolean = false

        init {
            if (length !in 1..32) {
                throw IllegalArgumentException("FixedBytes length must be between 1 and 32, got: $length")
            }
        }
    }

    data object Bytes : AbiType<io.ethers.core.types.Bytes> {
        override val abiType: kotlin.String = "bytes"
        override val classType = io.ethers.core.types.Bytes::class
        override val isDynamic: Boolean = true
    }

    data class Int(val bitSize: kotlin.Int) : AbiType<BigInteger> {
        override val abiType: kotlin.String = "int$bitSize"
        override val classType = BigInteger::class
        override val isDynamic: Boolean = false

        init {
            if (bitSize % 8 != 0 || bitSize <= 0 || bitSize > 256) {
                throw IllegalArgumentException("Unsupported bit size: $bitSize. Must be a multiple of 8 and between 8 and 256.")
            }
        }
    }

    data class UInt(val bitSize: kotlin.Int) : AbiType<BigInteger> {
        override val abiType: kotlin.String = "uint$bitSize"
        override val classType = BigInteger::class
        override val isDynamic: Boolean = false

        init {
            if (bitSize % 8 != 0 || bitSize <= 0 || bitSize > 256) {
                throw IllegalArgumentException("Unsupported bit size: $bitSize. Must be a multiple of 8 and between 8 and 256.")
            }
        }
    }

    data object Bool : AbiType<Boolean> {
        override val abiType: kotlin.String = "bool"
        override val classType = Boolean::class
        override val isDynamic: Boolean = false
    }

    data object String : AbiType<kotlin.String> {
        override val abiType: kotlin.String = "string"
        override val classType = kotlin.String::class
        override val isDynamic: Boolean = true
    }

    data class FixedArray<T : Any>(val length: kotlin.Int, val type: AbiType<T>) : AbiType<List<T>> {
        override val abiType: kotlin.String = "${type.abiType}[$length]"

        @Suppress("UNCHECKED_CAST")
        override val classType = List::class as KClass<List<T>>
        override val isDynamic: Boolean = type.isDynamic

        companion object {
            @JvmStatic
            @JvmName("ofStruct")
            operator fun <T : ContractStruct> invoke(length: kotlin.Int, factory: StructFactory<T>): FixedArray<T> {
                return FixedArray(length, factory.abi)
            }
        }
    }

    data class Array<T : Any>(val type: AbiType<T>) : AbiType<List<T>> {
        override val abiType: kotlin.String = "${type.abiType}[]"

        @Suppress("UNCHECKED_CAST")
        override val classType = List::class as KClass<List<T>>
        override val isDynamic: Boolean = true

        companion object {
            @JvmStatic
            @JvmName("ofStruct")
            operator fun <T : ContractStruct> invoke(factory: StructFactory<T>): Array<T> {
                return Array(factory.abi)
            }
        }
    }

    class Struct<T : ContractStruct>(
        override val classType: KClass<T>,
        val name: kotlin.String,
        factory: (List<Any>) -> T,
        val fields: List<Field>,
    ) : Tuple<T>(classType, factory, fields.map { it.type }), AbiType<T> {
        constructor(classType: KClass<T>, factory: (List<Any>) -> T, fields: List<Field>) : this(
            classType,
            classType.simpleName ?: throw IllegalArgumentException("Struct class must have a simple name"),
            factory,
            fields,
        )

        constructor(classType: KClass<T>, factory: (List<Any>) -> T, vararg fields: Field) : this(
            classType,
            factory,
            fields.toList(),
        )

        constructor(classType: KClass<T>, name: kotlin.String, factory: (List<Any>) -> T, vararg fields: Field) : this(
            classType,
            name,
            factory,
            fields.toList(),
        )

        constructor(classType: KClass<T>, factory: StructFactory<T>, fields: List<Field>) : this(
            classType,
            factory::fromTuple,
            fields,
        )

        constructor(classType: KClass<T>, name: kotlin.String, factory: StructFactory<T>, fields: List<Field>) : this(
            classType,
            name,
            factory::fromTuple,
            fields,
        )

        constructor(classType: KClass<T>, factory: StructFactory<T>, vararg fields: Field) : this(
            classType,
            factory,
            fields.toList(),
        )

        constructor(classType: KClass<T>, name: kotlin.String, factory: StructFactory<T>, vararg fields: Field) : this(
            classType,
            name,
            factory,
            fields.toList(),
        )

        /**
         * Get the root EIP-712 definition of this struct.
         *
         * Example:
         * ```
         * Mail(Person from,Person to,string contents)
         * ```
         * */
        val eip712RootType: kotlin.String = EIP712Codec.encodeRootType(this)

        // Racy single-check cache, like String.hashCode: a plain field, so reads carry no synchronization or volatile
        // cost. A race at worst computes the same hash twice. Hash keeps its bytes in a final field, which guarantees
        // the array contents are visible to any thread that sees the reference.
        private var eip712TypeHashCache: Hash? = null

        /**
         * Get the EIP-712 type hash of this struct, `keccak256(encodeType(this))`.
         *
         * Computed on first access and cached, so repeated struct hashing doesn't rebuild and re-hash the type string.
         * It is computed lazily so that struct types whose fields are filled in after construction hash correctly, and
         * cyclic ones fail only when hashed.
         *
         * Example, for `Mail(Person from,Person to,string contents)Person(string name,address wallet)`:
         * ```
         * 0xa0cedeb2dc280ba39b857546d74f5549c3a1d7bdc2dd96bf881f76108e23dac2
         * ```
         *
         * @throws IllegalStateException if the struct type definition is cyclic
         * */
        val eip712TypeHash: Hash
            get() {
                val cached = eip712TypeHashCache
                if (cached != null) return cached

                val hash = Hash(Hashing.keccak256(EIP712Codec.encodeType(this).encodeToByteArray()))
                eip712TypeHashCache = hash
                return hash
            }

        // Same racy single-check cache as eip712TypeHashCache. FinalRef keeps the map in a final field, which guarantees
        // the map's contents are visible to any thread that sees the reference.
        private var eip712TypeMapCache: FinalRef<Map<kotlin.String, List<EIP712Field>>>? = null

        /**
         * Get the EIP-712 type definitions of this struct and every struct it references, keyed by struct name, in the
         * format of `EIP712TypedData.types`. See [EIP712Codec.toTypeMap].
         *
         * Computed on first access and cached, so every access returns the same map. It is computed lazily for the same
         * reasons as [eip712TypeHash].
         *
         * Example, for `Mail(Person from,Person to,string contents)`:
         * ```
         * Mail   -> [from: Person, to: Person, contents: string]
         * Person -> [name: string, wallet: address]
         * ```
         *
         * @throws IllegalStateException if the struct contains a raw tuple, which EIP-712 doesn't support
         * */
        val eip712TypeMap: Map<kotlin.String, List<EIP712Field>>
            get() {
                val cached = eip712TypeMapCache
                if (cached != null) return cached.value

                val map = EIP712Codec.toTypeMap(this)
                eip712TypeMapCache = FinalRef(map)
                return map
            }

        override fun dataAsTuple(data: Any): List<Any> {
            return (data as ContractStruct).tuple
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Struct<*>) return false

            if (classType != other.classType) return false
            if (name != other.name) return false
            if (fields != other.fields) return false

            return true
        }

        override fun hashCode(): kotlin.Int {
            var result = classType.hashCode()
            result = 31 * result + name.hashCode()
            result = 31 * result + fields.hashCode()
            return result
        }

        override fun toString(): kotlin.String {
            return "Struct(classType=$classType, name=$name, fields=$fields)"
        }

        data class Field(val name: kotlin.String, val type: AbiType<*>) {
            constructor(name: kotlin.String, factory: StructFactory<*>) : this(name, factory.abi)
        }
    }

    open class Tuple<T : Any>(
        override val classType: KClass<T>,
        val factory: (List<Any>) -> T,
        val types: List<AbiType<*>>,
    ) : AbiType<T> {
        override val abiType: kotlin.String = run {
            val builder = StringBuilder("(")
            for (i in types.indices) {
                if (i != 0) {
                    builder.append(",")
                }
                builder.append(types[i].abiType)
            }

            builder.append(")").toString()
        }

        override val isDynamic: Boolean = types.any { it.isDynamic }

        @Suppress("UNCHECKED_CAST")
        open fun dataAsTuple(data: Any): List<Any> {
            return data as List<Any>
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other == null || this::class != other::class) return false

            other as Tuple<*>

            if (classType != other.classType) return false
            if (types != other.types) return false

            return true
        }

        override fun hashCode(): kotlin.Int {
            var result = classType.hashCode()
            result = 31 * result + types.hashCode()
            return result
        }

        override fun toString(): kotlin.String {
            return "Tuple(classType=$classType, types=$types)"
        }

        companion object {
            @Suppress("UNCHECKED_CAST")
            private val CLASS_TYPE_TUPLE = List::class as KClass<List<Any>>
            private val TUPLE_FACTORY: (List<Any>) -> List<Any> = { it }

            /**
             * Create a raw [Tuple] type from [types], represented as a list of elements.
             * */
            @JvmStatic
            @JvmName("ofTypes")
            operator fun invoke(vararg types: AbiType<*>): Tuple<out List<Any>> = invoke(types.toList())

            /**
             * Create a raw [Tuple] type from [types], represented as a list of elements.
             * */
            @JvmStatic
            @JvmName("ofTypes")
            operator fun invoke(types: List<AbiType<*>>): Tuple<out List<Any>> {
                return Tuple(CLASS_TYPE_TUPLE, TUPLE_FACTORY, types)
            }
        }
    }

    companion object {
        /**
         * A mapping of string representation to [AbiType] for all valid primitive types.
         *
         * A primitive EVM type is a type that doesn't require recursive type resolution. Primitive types
         * include address, bool, string, bytes, fixed-size bytes (bytes1-bytes32), and integer
         * types (int8-int256, uint8-uint256).
         */
        val PRIMITIVE_TYPES = createPrimitiveTypes()

        private fun createPrimitiveTypes(): Map<kotlin.String, AbiType<*>> {
            val ints = (8..256 step 8).associate { "int$it" to Int(it) }
            val uints = (8..256 step 8).associate { "uint$it" to UInt(it) }
            val fixedBytes = (1..32).associate { "bytes$it" to FixedBytes(it) }

            return ints + uints + fixedBytes + mapOf(
                "address" to Address,
                "bytes" to Bytes,
                "int" to Int(256),
                "uint" to UInt(256),
                "bool" to Bool,
                "string" to String,
            )
        }

        /**
         * Construct [canonicalSignature] from name and types, and compute [Hashing.keccak256] hash of it.
         * */
        @JvmStatic
        fun computeSignatureHash(name: kotlin.String, types: List<AbiType<*>>): ByteArray {
            return Hashing.keccak256(canonicalSignature(name, types).encodeToByteArray())
        }

        /**
         * Construct canonical signature from [name] and [types].
         * */
        @JvmStatic
        fun canonicalSignature(name: kotlin.String, types: List<AbiType<*>>): kotlin.String {
            return "$name(${types.joinToString(",") { it.abiType }})"
        }

        /**
         * Parse [signature] into a single [AbiType]. Only raw [Tuple] is supported.
         * */
        @JvmStatic
        fun parseType(signature: kotlin.String): AbiType<*> {
            val types = parseSignature(signature)
            if (types.size != 1) {
                throw IllegalArgumentException("Expected a single type, got: $signature")
            }
            return types.single()
        }

        /**
         * Parse [signature] into a list of [AbiType]. Only raw [Tuple] is supported.
         * */
        @JvmStatic
        fun parseSignature(signature: kotlin.String): List<AbiType<*>> {
            return AbiTypeSignatureParser(signature).parseTypes()
        }
    }
}

private class AbiTypeSignatureParser(private val signature: String) {
    private var pos = 0

    fun parseTypes(): List<AbiType<*>> {
        val result = ArrayList<AbiType<*>>()

        while (pos < signature.length) {
            result.add(parseNextType())

            if (pos < signature.length && signature[pos] == ',') {
                pos++ // Skip comma
            } else {
                break // No more types
            }
        }

        return result
    }

    private fun parseNextType(): AbiType<*> {
        skipWhitespace()

        if (pos >= signature.length) {
            throw IllegalArgumentException("Unexpected end of signature")
        }

        // Parse tuple
        val type = when {
            signature[pos] == '(' -> {
                pos++ // Skip opening parenthesis
                val types = parseTypes()
                if (pos >= signature.length || signature[pos] != ')') {
                    throw IllegalArgumentException("Expected closing parenthesis")
                }

                pos++ // Skip closing parenthesis

                Tuple(types)
            }
            // Parse base type name - only until space, bracket, comma, or closing parenthesis
            else -> {
                val start = pos
                while (pos < signature.length &&
                    signature[pos] != ',' &&
                    signature[pos] != ')' &&
                    signature[pos] != '[' &&
                    !signature[pos].isWhitespace()
                ) {
                    pos++
                }

                if (pos == start) {
                    throw IllegalArgumentException("Expected type name at position $pos in: $signature")
                }

                val typeName = signature.substring(start, pos)
                PRIMITIVE_TYPES[typeName] ?: throw IllegalArgumentException("Invalid token type: $typeName")
            }
        }

        // Check for array suffix
        val typeWithArrays = parseArraySuffix(type)
        skipToNextTypeOrEnd()
        return typeWithArrays
    }

    private fun parseArraySuffix(baseType: AbiType<*>): AbiType<*> {
        skipWhitespace()

        var currentType = baseType
        while (pos < signature.length && signature[pos] == '[') {
            pos++ // Skip opening bracket
            skipWhitespace()

            when {
                // Dynamic array
                pos < signature.length && signature[pos] == ']' -> {
                    pos++ // Skip closing bracket
                    currentType = Array(currentType)
                }
                // Fixed array - parse length
                else -> {
                    val lengthStart = pos
                    while (pos < signature.length && signature[pos] != ']') {
                        if (!signature[pos].isDigit()) {
                            throw IllegalArgumentException("Invalid array length")
                        }
                        pos++
                    }

                    if (pos >= signature.length) {
                        throw IllegalArgumentException("Expected closing bracket")
                    }

                    val length = signature.substring(lengthStart, pos).toInt()
                    pos++ // Skip closing bracket
                    currentType = FixedArray(length, currentType)
                }
            }

            skipWhitespace()
        }

        return currentType
    }

    private fun skipToNextTypeOrEnd() {
        // Skip everything until we reach comma, closing paren, or end of string
        while (pos < signature.length &&
            signature[pos] != ',' &&
            signature[pos] != ')'
        ) {
            pos++
        }
    }

    private fun skipWhitespace() {
        while (pos < signature.length && signature[pos].isWhitespace()) {
            pos++
        }
    }
}
