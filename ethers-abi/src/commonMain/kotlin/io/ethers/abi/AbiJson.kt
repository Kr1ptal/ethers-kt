@file:OptIn(ExperimentalSerializationApi::class)

package io.ethers.abi

import io.ethers.abi.error.CustomContractError
import io.ethers.abi.error.CustomErrorFactory
import io.ethers.core.FastHex
import io.ethers.core.types.Address
import io.ethers.core.types.Bytes
import io.ethers.core.types.Log
import io.github.artificialpb.bignum.BigInteger
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.jvm.JvmOverloads
import kotlin.jvm.JvmStatic

/**
 * The JSON form of a generated struct, event or custom error, entirely separate from its ABI encoding.
 *
 * Contract wrappers generated with kotlinx.serialization support enabled give each of those types a nested
 * `JsonSerializer` object extending this class, and annotate the type with `@Serializable(with = ...)`, so with the
 * kotlinx.serialization compiler plugin applied `Json.encodeToString(value)` finds it. Without the plugin, pass the
 * serializer explicitly: `Json.encodeToString(Type.JsonSerializer, value)`.
 *
 * The representation is JSON only, and lossless, see [AbiJson]. Unknown object keys are rejected unless the `Json`
 * instance ignores unknown keys.
 * */
abstract class AbiJsonSerializer<T : Any>(serialName: String) : KSerializer<T> {
    final override val descriptor: SerialDescriptor = SerialDescriptor(serialName, JsonElement.serializer().descriptor)

    /**
     * The JSON form of [value].
     *
     * @throws AbiJsonException if [value] holds something its ABI type cannot represent, e.g. an out of range integer.
     * */
    abstract fun toJson(value: T): JsonElement

    /**
     * The value [element] represents. Object keys the type does not declare are rejected unless [ignoreUnknownKeys].
     *
     * @throws AbiJsonException if [element] is invalid, with the path of the offending value.
     * */
    abstract fun fromJson(element: JsonElement, ignoreUnknownKeys: Boolean): T

    /**
     * The value [element] represents, rejecting object keys the type does not declare.
     * */
    fun fromJson(element: JsonElement): T = fromJson(element, false)

    final override fun serialize(encoder: Encoder, value: T) {
        val json = encoder as? JsonEncoder ?: throw SerializationException("${descriptor.serialName} can only be encoded as JSON")
        json.encodeJsonElement(toJson(value))
    }

    final override fun deserialize(decoder: Decoder): T {
        val json = decoder as? JsonDecoder ?: throw SerializationException("${descriptor.serialName} can only be decoded from JSON")
        return fromJson(json.decodeJsonElement(), json.json.configuration.ignoreUnknownKeys)
    }
}

/**
 * The JSON form of the struct [factory] creates: an object keyed by the ABI field names. Also usable for a
 * hand-written [ContractStruct]: `object OrderJson : StructJsonSerializer<Order>("Order", Order)`.
 * */
open class StructJsonSerializer<T : ContractStruct>(
    serialName: String,
    private val factory: StructFactory<T>,
) : AbiJsonSerializer<T>(serialName) {
    override fun toJson(value: T): JsonElement = AbiJson.encode(factory.abi, value)

    override fun fromJson(element: JsonElement, ignoreUnknownKeys: Boolean): T = AbiJson.decode(factory.abi, element, ignoreUnknownKeys)
}

private const val ARGS = "args"
private const val ERROR_NAME = "errorName"

/**
 * The JSON form of an event or custom error, whose ABI arguments are an object under `args`.
 *
 * @param owner name of the event or error.
 * @param names names of the arguments, in ABI order.
 * @param types types of the arguments, in ABI order.
 * */
sealed class ArgumentsJsonSerializer<T : Any>(
    serialName: String,
    internal val owner: String,
    internal val names: List<String>,
    private val types: List<AbiType<*>>,
) : AbiJsonSerializer<T>(serialName) {
    /**
     * The arguments of [value], in ABI order.
     * */
    protected abstract fun toTuple(value: T): List<Any>

    internal fun encodeArgs(value: T): JsonObject = AbiJson.at({ ARGS }) { AbiJson.encodeFields(names, types, toTuple(value)) }

    internal fun decodeArgs(fields: JsonObject, ignoreUnknownKeys: Boolean): List<Any> {
        val args = fields[ARGS] ?: throw AbiJsonException(ARGS, "Missing field of $owner")
        return AbiJson.at({ ARGS }) { AbiJson.decodeFields(owner, names, types, args, ignoreUnknownKeys) }
    }
}

/**
 * The JSON form of the custom error [factory] creates: its ABI name as `errorName`, and `args`, an object of its
 * arguments keyed by [names], in ABI order. JSON of an error with another name is rejected.
 * */
abstract class ErrorJsonSerializer<T : CustomContractError>(
    serialName: String,
    private val factory: CustomErrorFactory<T>,
    names: List<String>,
) : ArgumentsJsonSerializer<T>(serialName, factory.abi.name, names, factory.abi.inputs) {
    override fun toJson(value: T): JsonElement = JsonObject(mapOf(ERROR_NAME to JsonPrimitive(owner), ARGS to encodeArgs(value)))

    override fun fromJson(element: JsonElement, ignoreUnknownKeys: Boolean): T {
        val fields = AbiJson.decodeObject(owner, element)
        val name = AbiJson.decodeErrorName(owner, fields)
        if (name != owner) throw AbiJsonException(ERROR_NAME, "Expected $owner, got $name")
        if (!ignoreUnknownKeys) {
            val unknown = fields.keys.firstOrNull { it != ERROR_NAME && it != ARGS }
            if (unknown != null) throw AbiJsonException("", "Unknown field '$unknown' of $owner")
        }
        return factory.decode(decodeArgs(fields, ignoreUnknownKeys))
    }
}

/**
 * The JSON form of the event [factory] creates: the fields of its [ContractEvent.log], as in the JSON form of [Log], and
 * `args`, an object of the event's arguments keyed by [names], in ABI order. It can therefore also be read as a [Log] by
 * a `Json` instance that ignores unknown keys.
 *
 * A decoded event equals the one it was encoded from. Its arguments come from `args`, and are not checked against the
 * topics and data of the log: for JSON from an untrusted source, use `factory.decodeOrNull(event.log)`. An argument that
 * is indexed and not a value type is its `bytes32` hash, as in the event class.
 * */
abstract class EventJsonSerializer<T : ContractEvent>(
    serialName: String,
    internal val factory: EventFactory<T>,
    names: List<String>,
) : ArgumentsJsonSerializer<T>(serialName, factory.abi.name, names, factory.abi.tokens.map { it.type }) {
    override fun toJson(value: T): JsonElement {
        val fields = LinkedHashMap<String, JsonElement>(AbiJson.encodeLog(value.log))
        fields[ARGS] = encodeArgs(value)
        return JsonObject(fields)
    }

    override fun fromJson(element: JsonElement, ignoreUnknownKeys: Boolean): T {
        val fields = AbiJson.decodeObject(owner, element)
        val args = decodeArgs(fields, ignoreUnknownKeys)
        return factory.decode(AbiJson.decodeLog(owner, JsonObject(fields - ARGS), ignoreUnknownKeys), args)
    }
}

/**
 * The JSON form of any custom error of a contract, which is that of the concrete error.
 *
 * The error to decode is found by its `errorName`. Overloaded errors share it, so are told apart by the names, and then
 * the values, of their arguments. JSON that still represents more than one of them is rejected, rather than guessed at.
 * */
abstract class SealedErrorJsonSerializer<T : CustomContractError>(
    serialName: String,
    private val serializers: List<ErrorJsonSerializer<out T>>,
) : AbiJsonSerializer<T>(serialName) {
    /**
     * The serializer of the concrete type of [value].
     * */
    protected abstract fun serializerOf(value: T): ErrorJsonSerializer<out T>

    @Suppress("UNCHECKED_CAST")
    override fun toJson(value: T): JsonElement = (serializerOf(value) as ErrorJsonSerializer<T>).toJson(value)

    override fun fromJson(element: JsonElement, ignoreUnknownKeys: Boolean): T {
        val owner = descriptor.serialName
        val fields = AbiJson.decodeObject(owner, element)
        val name = AbiJson.decodeErrorName(owner, fields)
        val candidates = serializers.filter { it.owner == name }
        if (candidates.isEmpty()) throw AbiJsonException(ERROR_NAME, "Unknown error '$name' of $owner")
        return AbiJson.decodeOneOf(candidates, fields, ignoreUnknownKeys)
    }
}

/**
 * The JSON form of any event of a contract, which is that of the concrete event.
 *
 * The event to decode is found by matching the log against each event, as [EventFactory.isLogValid] does, so it fails for
 * an event constructed with a made up log. Where several match, as anonymous events can, they are told apart by the
 * names, and then the values, of their arguments. JSON that still represents more than one of them is rejected, rather
 * than guessed at.
 * */
abstract class SealedEventJsonSerializer<T : ContractEvent>(
    serialName: String,
    private val serializers: List<EventJsonSerializer<out T>>,
) : AbiJsonSerializer<T>(serialName) {
    /**
     * The serializer of the concrete type of [value].
     * */
    protected abstract fun serializerOf(value: T): EventJsonSerializer<out T>

    @Suppress("UNCHECKED_CAST")
    override fun toJson(value: T): JsonElement = (serializerOf(value) as EventJsonSerializer<T>).toJson(value)

    override fun fromJson(element: JsonElement, ignoreUnknownKeys: Boolean): T {
        val owner = descriptor.serialName
        val fields = AbiJson.decodeObject(owner, element)
        val log = AbiJson.decodeLog(owner, JsonObject(fields - ARGS), ignoreUnknownKeys)
        val matching = serializers.filter { it.factory.isLogValid(log) }
        if (matching.isEmpty()) throw AbiJsonException("", "Log does not match any event of $owner")

        // a topic ID identifies an event, while an anonymous one matches any log with as many topics
        val identified = matching.filter { !it.factory.abi.isAnonymous }
        return AbiJson.decodeOneOf(identified.ifEmpty { matching }, fields, ignoreUnknownKeys)
    }
}

/**
 * A value that does not match its ABI type, or JSON that does not represent one. [path] locates it within the encoded
 * or decoded value, such as `order.amounts[2]`, and is empty for the value itself.
 * */
class AbiJsonException(val path: String, val reason: String, cause: Throwable? = null) :
    SerializationException(if (path.isEmpty()) reason else "$path: $reason", cause)

/**
 * Conversions between ABI values and JSON, which the `JsonSerializer`s of generated types are built on.
 *
 * The representation, which never routes a value through a JSON double:
 *
 * - `address`: a `0x`-prefixed lowercase hex string. Any case is read, without verifying a checksum.
 * - `bool`: a JSON boolean. The strings `"true"` and `"false"` are read as well.
 * - `int<N>`, `uint<N>`: a decimal string, such as `"-42"`, whatever the size. A JSON integer is read as well. A
 *   leading `+` or zero, `-0`, a fraction, an exponent and a value out of range of the type are rejected.
 * - `bytes`, `bytes<N>`: a `0x`-prefixed hex string. A `bytes<N>` must have exactly N bytes.
 * - `string`: a JSON string.
 * - `T[]`, `T[N]`: a JSON array. A `T[N]` must have exactly N elements.
 * - A struct: an object keyed by the ABI field names, in declaration order, even where the Kotlin property is renamed.
 *   All fields are required.
 * - A raw tuple: an array of its fields.
 * - A custom error: an object of its name as `errorName` and its arguments as an object under `args`, where an unnamed
 *   argument at position `i` is `arg<i>`, see [ErrorJsonSerializer].
 * - An event: the JSON form of its [Log], with the arguments as an object under `args`, see [EventJsonSerializer].
 *
 * The form of a struct is also a valid EIP-712 `message` of `eth_signTypedData_v4`, and the `message` of an
 * `EIP712TypedData` created from a struct can be read back into it.
 * */
object AbiJson {
    private val LOG_IGNORING_UNKNOWN_KEYS = Json { ignoreUnknownKeys = true }
    private val INTEGER = Regex("-?(0|[1-9][0-9]*)")

    // uint256 has at most 78 digits, int256 at most 77 and a sign; anything longer is out of range without parsing it
    private const val MAX_INTEGER_LENGTH = 78

    /**
     * Encode [value] of ABI type [type].
     *
     * @throws AbiJsonException if [value] is not a value of [type].
     * */
    @JvmStatic
    fun encode(type: AbiType<*>, value: Any): JsonElement = when (type) {
        AbiType.Address -> JsonPrimitive(cast<Address>(type, value).toString())
        AbiType.Bool -> JsonPrimitive(cast<Boolean>(type, value))
        AbiType.String -> JsonPrimitive(cast<String>(type, value))
        AbiType.Bytes -> JsonPrimitive(cast<Bytes>(type, value).toString())
        is AbiType.FixedBytes -> JsonPrimitive(checkSize(type, cast<Bytes>(type, value)).toString())
        is AbiType.Int -> JsonPrimitive(checkRange(type, cast<BigInteger>(type, value), type.bitSize, true).toString())
        is AbiType.UInt -> JsonPrimitive(checkRange(type, cast<BigInteger>(type, value), type.bitSize, false).toString())
        is AbiType.Array<*> -> encodeElements(type.type, cast<List<Any>>(type, value))
        is AbiType.FixedArray<*> -> {
            val elements = cast<List<Any>>(type, value)
            checkLength(type, elements.size, type.length)
            encodeElements(type.type, elements)
        }
        is AbiType.Struct<*> -> encodeFields(type.fields.size, cast<ContractStruct>(type, value).tuple, { type.fields[it].name }, { type.types[it] })
        is AbiType.Tuple<*> -> {
            val fields = type.dataAsTuple(value)
            checkLength(type, fields.size, type.types.size)
            JsonArray(List(fields.size) { i -> at({ "[$i]" }) { encode(type.types[i], fields[i]) } })
        }
    }

    /**
     * Decode [element] as a value of ABI type [type]. Keys a struct does not declare are rejected unless
     * [ignoreUnknownKeys].
     *
     * @throws AbiJsonException if [element] does not represent a value of [type].
     * */
    @JvmStatic
    @JvmOverloads
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> decode(type: AbiType<T>, element: JsonElement, ignoreUnknownKeys: Boolean = false): T {
        return decodeAny(type, element, ignoreUnknownKeys) as T
    }

    internal fun encodeFields(names: List<String>, types: List<AbiType<*>>, values: List<Any>): JsonObject {
        return encodeFields(names.size, values, { names[it] }, { types[it] })
    }

    internal fun decodeFields(
        owner: String,
        names: List<String>,
        types: List<AbiType<*>>,
        element: JsonElement,
        ignoreUnknownKeys: Boolean,
    ): List<Any> {
        return decodeFields(owner, names.size, element, ignoreUnknownKeys, { names[it] }, { types[it] })
    }

    internal fun decodeObject(owner: String, element: JsonElement): JsonObject {
        return element as? JsonObject ?: fail("Expected a JSON object for $owner, got ${describe(element)}")
    }

    internal fun decodeErrorName(owner: String, fields: JsonObject): String {
        val name = fields[ERROR_NAME] ?: throw AbiJsonException(ERROR_NAME, "Missing field of $owner")
        return at({ ERROR_NAME }) { string(AbiType.String, name, "a JSON string") }
    }

    /**
     * Decode [fields] with the only one of [candidates] whose arguments it represents.
     * */
    internal fun <T : Any> decodeOneOf(
        candidates: List<ArgumentsJsonSerializer<out T>>,
        fields: JsonObject,
        ignoreUnknownKeys: Boolean,
    ): T {
        if (candidates.size == 1) return candidates[0].fromJson(fields, ignoreUnknownKeys)

        // exact names first: with unknown keys ignored, an overload with fewer arguments would match as well
        val keys = (fields[ARGS] as? JsonObject)?.keys
        val named = candidates.filter { it.names.size == keys?.size && keys.containsAll(it.names) }.ifEmpty { candidates }
        if (named.size == 1) return named[0].fromJson(fields, ignoreUnknownKeys)

        val decoded = ArrayList<T>(1)
        for (candidate in named) {
            try {
                decoded.add(candidate.fromJson(fields, ignoreUnknownKeys))
            } catch (_: AbiJsonException) {
                // not this one
            }
        }

        val names = named.joinToString { it.descriptor.serialName }
        return when (decoded.size) {
            0 -> throw AbiJsonException(ARGS, "Does not match any of: $names")
            1 -> decoded[0]
            else -> throw AbiJsonException(ARGS, "Ambiguous, matches more than one of: $names")
        }
    }

    internal fun encodeLog(log: Log): JsonObject = Json.encodeToJsonElement(Log.serializer(), log) as JsonObject

    internal fun decodeLog(owner: String, fields: JsonObject, ignoreUnknownKeys: Boolean): Log {
        val json = if (ignoreUnknownKeys) LOG_IGNORING_UNKNOWN_KEYS else Json
        return try {
            json.decodeFromJsonElement(Log.serializer(), fields)
        } catch (e: IllegalArgumentException) {
            // SerializationException is one too
            throw AbiJsonException("", "Invalid log of $owner: ${e.message}", e)
        }
    }

    private fun decodeAny(type: AbiType<*>, element: JsonElement, ignoreUnknownKeys: Boolean): Any = when (type) {
        AbiType.Address -> {
            val bytes = decodeHex(type, element)
            if (bytes.size != 20) fail("Expected 20 bytes for address, got ${bytes.size}")
            Address(bytes)
        }
        AbiType.Bool -> when ((element as? JsonPrimitive)?.content) {
            "true" -> true
            "false" -> false
            else -> fail("Expected a JSON boolean for bool, got ${describe(element)}")
        }
        AbiType.String -> string(type, element, "a JSON string")
        AbiType.Bytes -> Bytes(decodeHex(type, element))
        is AbiType.FixedBytes -> checkSize(type, Bytes(decodeHex(type, element)))
        is AbiType.Int -> decodeInteger(type, element, type.bitSize, true)
        is AbiType.UInt -> decodeInteger(type, element, type.bitSize, false)
        is AbiType.Array<*> -> decodeElements(type.type, array(type, element), ignoreUnknownKeys)
        is AbiType.FixedArray<*> -> {
            val elements = array(type, element)
            checkLength(type, elements.size, type.length)
            decodeElements(type.type, elements, ignoreUnknownKeys)
        }
        is AbiType.Struct<*> -> type.factory(decodeFields(type.name, type.fields.size, element, ignoreUnknownKeys, { type.fields[it].name }, { type.types[it] }))
        is AbiType.Tuple<*> -> {
            val fields = array(type, element)
            checkLength(type, fields.size, type.types.size)
            type.factory(List(fields.size) { i -> at({ "[$i]" }) { decodeAny(type.types[i], fields[i], ignoreUnknownKeys) } })
        }
    }

    private inline fun encodeFields(
        size: Int,
        values: List<Any>,
        name: (Int) -> String,
        type: (Int) -> AbiType<*>,
    ): JsonObject {
        if (values.size != size) fail("Expected $size fields, got ${values.size}")
        val map = LinkedHashMap<String, JsonElement>(size * 2)
        for (i in 0..<size) {
            map[name(i)] = at({ name(i) }) { encode(type(i), values[i]) }
        }
        return JsonObject(map)
    }

    private inline fun decodeFields(
        owner: String,
        size: Int,
        element: JsonElement,
        ignoreUnknownKeys: Boolean,
        name: (Int) -> String,
        type: (Int) -> AbiType<*>,
    ): List<Any> {
        val obj = decodeObject(owner, element)
        val values = ArrayList<Any>(size)
        for (i in 0..<size) {
            val value = obj[name(i)] ?: throw AbiJsonException(name(i), "Missing field of $owner")
            values.add(at({ name(i) }) { decodeAny(type(i), value, ignoreUnknownKeys) })
        }

        // all fields are present, so any further key is unknown
        if (!ignoreUnknownKeys && obj.size != size) {
            val unknown = obj.keys.first { key -> (0..<size).none { name(it) == key } }
            fail("Unknown field '$unknown' of $owner")
        }
        return values
    }

    private fun encodeElements(type: AbiType<*>, elements: List<Any>): JsonArray {
        return JsonArray(List(elements.size) { i -> at({ "[$i]" }) { encode(type, elements[i]) } })
    }

    private fun decodeElements(type: AbiType<*>, elements: JsonArray, ignoreUnknownKeys: Boolean): List<Any> {
        return List(elements.size) { i -> at({ "[$i]" }) { decodeAny(type, elements[i], ignoreUnknownKeys) } }
    }

    private fun decodeHex(type: AbiType<*>, element: JsonElement): ByteArray {
        val hex = string(type, element, "a 0x-prefixed hex string")
        if (!hex.startsWith("0x")) fail("Expected a 0x-prefixed hex string for ${type.abiType}, got \"$hex\"")
        // an odd number of digits does not say which byte is incomplete, while FastHex would pad it
        if (hex.length % 2 != 0) fail("Expected an even number of hex digits for ${type.abiType}, got \"$hex\"")
        if (hex.length == 2) return Bytes.EMPTY.asByteArray()
        if (!FastHex.isValidHex(hex)) fail("Invalid hex string for ${type.abiType}: \"$hex\"")
        return FastHex.decodeUnsafe(hex)
    }

    private fun decodeInteger(type: AbiType<*>, element: JsonElement, bits: Int, signed: Boolean): BigInteger {
        val content = (element as? JsonPrimitive)?.content
        if (content == null || content == "-0" || !INTEGER.matches(content)) {
            fail("Expected a decimal string or JSON integer for ${type.abiType}, got ${describe(element)}")
        }
        if (content.length > MAX_INTEGER_LENGTH) fail("Value is out of range for ${type.abiType}")
        return checkRange(type, BigInteger(content), bits, signed)
    }

    private fun string(type: AbiType<*>, element: JsonElement, expected: String): String {
        if (element !is JsonPrimitive || !element.isString) fail("Expected $expected for ${type.abiType}, got ${describe(element)}")
        return element.content
    }

    private fun array(type: AbiType<*>, element: JsonElement): JsonArray {
        return element as? JsonArray ?: fail("Expected a JSON array for ${type.abiType}, got ${describe(element)}")
    }

    private fun checkRange(type: AbiType<*>, value: BigInteger, bits: Int, signed: Boolean): BigInteger {
        val fits = if (signed) value.bitLength() < bits else value.signum() >= 0 && value.bitLength() <= bits
        if (!fits) fail("Value $value is out of range for ${type.abiType}")
        return value
    }

    private fun checkSize(type: AbiType.FixedBytes, value: Bytes): Bytes {
        if (value.size != type.length) fail("Expected ${type.length} bytes for ${type.abiType}, got ${value.size}")
        return value
    }

    private fun checkLength(type: AbiType<*>, size: Int, expected: Int) {
        if (size != expected) fail("Expected $expected elements for ${type.abiType}, got $size")
    }

    private inline fun <reified T> cast(type: AbiType<*>, value: Any): T {
        return value as? T ?: fail("Expected ${T::class.simpleName} for ${type.abiType}, got ${value::class.simpleName}")
    }

    /**
     * Run [convert] for the value at [path] within the current one, a field name or an `[index]`, which is only built on failure.
     * */
    internal inline fun <T> at(path: () -> String, convert: () -> T): T = try {
        convert()
    } catch (e: AbiJsonException) {
        val segment = path()
        val fullPath = when {
            e.path.isEmpty() -> segment
            e.path.startsWith("[") -> segment + e.path
            else -> "$segment.${e.path}"
        }
        throw AbiJsonException(fullPath, e.reason, e.cause)
    }

    private fun fail(reason: String): Nothing = throw AbiJsonException("", reason)

    private fun describe(element: JsonElement): String = when (element) {
        is JsonNull -> "null"
        is JsonObject -> "an object"
        is JsonArray -> "an array"
        is JsonPrimitive -> if (element.isString) "\"${element.content}\"" else element.content
    }
}
