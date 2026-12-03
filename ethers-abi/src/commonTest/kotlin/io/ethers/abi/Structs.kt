package io.ethers.abi

import io.ethers.core.types.Address
import io.ethers.core.types.Bytes
import io.github.artificialpb.bignum.BigInteger

data class Inbox(val name: String, val mails: List<Mail>) : ContractStruct {
    override val tuple: List<Any> = listOf(name, mails)
    override val abiType: AbiType.Struct<*>
        get() = abi

    companion object : StructFactory<Inbox> {
        override val abi: AbiType.Struct<Inbox> = AbiType.Struct(
            Inbox::class,
            ::fromTuple,
            AbiType.Struct.Field("name", AbiType.String),
            AbiType.Struct.Field("mails", AbiType.Array(Mail)),
        )

        @Suppress("UNCHECKED_CAST")
        override fun fromTuple(data: List<Any>): Inbox {
            return Inbox(
                data[0] as String,
                data[1] as List<Mail>,
            )
        }
    }
}

data class Mail(val from: Person, val to: Person, val contents: String) : ContractStruct {
    override val tuple: List<Any> = listOf(from, to, contents)
    override val abiType: AbiType.Struct<*>
        get() = abi

    companion object : StructFactory<Mail> {
        override val abi: AbiType.Struct<Mail> = AbiType.Struct(
            Mail::class,
            ::fromTuple,
            AbiType.Struct.Field("from", Person),
            AbiType.Struct.Field("to", Person),
            AbiType.Struct.Field("contents", AbiType.String),
        )

        override fun fromTuple(data: List<Any>): Mail {
            return Mail(
                data[0] as Person,
                data[1] as Person,
                data[2] as String,
            )
        }
    }
}

data class Person(val name: String, val wallet: Address) : ContractStruct {
    override val tuple: List<Any> = listOf(name, wallet)
    override val abiType: AbiType.Struct<*>
        get() = abi

    companion object : StructFactory<Person> {
        override val abi: AbiType.Struct<Person> = AbiType.Struct(
            Person::class,
            ::fromTuple,
            AbiType.Struct.Field("name", AbiType.String),
            AbiType.Struct.Field("wallet", AbiType.Address),
        )

        override fun fromTuple(data: List<Any>): Person {
            return Person(data[0] as String, data[1] as Address)
        }
    }
}

/**
 * A struct with a field of every EIP-712 encoded kind, for comparing the struct and map-based hashing paths.
 * */
data class AllTypes(
    val u8: BigInteger,
    val u256: BigInteger,
    val i8: BigInteger,
    val i256: BigInteger,
    val flag: Boolean,
    val wallet: Address,
    val data: Bytes,
    val hash: Bytes,
    val text: String,
    val numbers: List<BigInteger>,
    val hashes: List<Bytes>,
    val owner: Person,
    val people: List<Person>,
) : ContractStruct {
    override val tuple: List<Any> =
        listOf(u8, u256, i8, i256, flag, wallet, data, hash, text, numbers, hashes, owner, people)
    override val abiType: AbiType.Struct<*>
        get() = abi

    companion object : StructFactory<AllTypes> {
        override val abi: AbiType.Struct<AllTypes> = AbiType.Struct(
            AllTypes::class,
            ::fromTuple,
            AbiType.Struct.Field("u8", AbiType.UInt(8)),
            AbiType.Struct.Field("u256", AbiType.UInt(256)),
            AbiType.Struct.Field("i8", AbiType.Int(8)),
            AbiType.Struct.Field("i256", AbiType.Int(256)),
            AbiType.Struct.Field("flag", AbiType.Bool),
            AbiType.Struct.Field("wallet", AbiType.Address),
            AbiType.Struct.Field("data", AbiType.Bytes),
            AbiType.Struct.Field("hash", AbiType.FixedBytes(32)),
            AbiType.Struct.Field("text", AbiType.String),
            AbiType.Struct.Field("numbers", AbiType.Array(AbiType.UInt(256))),
            AbiType.Struct.Field("hashes", AbiType.FixedArray(2, AbiType.FixedBytes(32))),
            AbiType.Struct.Field("owner", Person),
            AbiType.Struct.Field("people", AbiType.Array(Person)),
        )

        @Suppress("UNCHECKED_CAST")
        override fun fromTuple(data: List<Any>): AllTypes {
            return AllTypes(
                data[0] as BigInteger,
                data[1] as BigInteger,
                data[2] as BigInteger,
                data[3] as BigInteger,
                data[4] as Boolean,
                data[5] as Address,
                data[6] as Bytes,
                data[7] as Bytes,
                data[8] as String,
                data[9] as List<BigInteger>,
                data[10] as List<Bytes>,
                data[11] as Person,
                data[12] as List<Person>,
            )
        }
    }
}

/**
 * Hand-written struct with an explicit EIP-712 type name, which is not a valid Solidity or Kotlin identifier.
 * */
data class Withdraw(
    val destination: Address,
    val amount: BigInteger,
    val asset: String,
    val nonce: BigInteger,
) : ContractStruct {
    override val tuple: List<Any> = listOf(destination, amount, asset, nonce)
    override val abiType: AbiType.Struct<*>
        get() = abi

    companion object : StructFactory<Withdraw> {
        const val TYPE_NAME = "Exchange:Withdraw"

        override val abi: AbiType.Struct<Withdraw> = AbiType.Struct(
            Withdraw::class,
            TYPE_NAME,
            ::fromTuple,
            AbiType.Struct.Field("destination", AbiType.Address),
            AbiType.Struct.Field("amount", AbiType.UInt(256)),
            AbiType.Struct.Field("asset", AbiType.String),
            AbiType.Struct.Field("nonce", AbiType.UInt(64)),
        )

        override fun fromTuple(data: List<Any>): Withdraw {
            return Withdraw(
                data[0] as Address,
                data[1] as BigInteger,
                data[2] as String,
                data[3] as BigInteger,
            )
        }
    }
}
