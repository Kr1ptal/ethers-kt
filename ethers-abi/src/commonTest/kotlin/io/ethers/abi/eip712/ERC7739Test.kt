package io.ethers.abi.eip712

import io.ethers.abi.AbiCodec
import io.ethers.abi.AbiType
import io.ethers.abi.ContractStruct
import io.ethers.abi.Mail
import io.ethers.abi.Person
import io.ethers.core.Kotlinx
import io.ethers.core.types.Address
import io.ethers.core.types.Bytes
import io.ethers.core.types.Hash
import io.ethers.crypto.Hashing
import io.ethers.signers.PrivateKeySigner
import io.github.artificialpb.bignum.BigInteger
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain

class ERC7739Test : FunSpec({
    val signer = PrivateKeySigner("0x4c0883a69102937d6231471b5dbb6204fe5129617082792ae468d01a3f362318")

    val mail = Mail(
        from = Person("Cow", Address("0xCD2a3d9F938E13CD947Ec05AbC7FE734Df8DD826")),
        to = Person("Bob", Address("0xbBbBBBBbbBBBbbbBbbBbbbbBBbBbbbbBbBbbBBbB")),
        contents = "Hello, Bob!",
    )
    val appDomain = EIP712Domain(
        name = "Ether Mail",
        version = "1",
        chainId = BigInteger("1"),
        verifyingContract = Address("0xCcCCccccCCCCcCCCCCCcCcCccCcCCCcCcccccccC"),
    )
    val accountSalt = Bytes("0x" + "11".repeat(32))
    val accountDomain = EIP712Domain(
        name = "Smart Account",
        version = "1.0.0",
        chainId = BigInteger("1"),
        verifyingContract = Address("0x1234567890123456789012345678901234567890"),
        salt = accountSalt,
    )

    val mailType = "Mail(Person from,Person to,string contents)Person(string name,address wallet)"

    context("TypedDataSign hash") {
        // the formula of the ERC-7739 reference implementation, built by hand rather than through EIP712Codec
        test("matches the hash an ERC-7739 account computes") {
            val typeHash = Hashing.keccak256(
                (
                    "TypedDataSign(Mail contents,string name,string version,uint256 chainId,address verifyingContract," +
                        "bytes32 salt)$mailType"
                    ).encodeToByteArray(),
            )
            val structHash = Hashing.keccak256(
                AbiCodec.encode(
                    listOf(
                        AbiType.FixedBytes(32),
                        AbiType.FixedBytes(32),
                        AbiType.FixedBytes(32),
                        AbiType.FixedBytes(32),
                        AbiType.UInt(256),
                        AbiType.Address,
                        AbiType.FixedBytes(32),
                    ),
                    listOf(
                        Bytes(typeHash),
                        Bytes(EIP712Codec.hashStruct(mail)),
                        Bytes(Hashing.keccak256("Smart Account".encodeToByteArray())),
                        Bytes(Hashing.keccak256("1.0.0".encodeToByteArray())),
                        BigInteger("1"),
                        Address("0x1234567890123456789012345678901234567890"),
                        accountSalt,
                    ),
                ),
            )
            val expected = Hashing.keccak256(byteArrayOf(0x19, 0x01) + appDomain.separator + structHash)

            val typedData = ERC7739.typedDataSign(mail, appDomain, accountDomain)

            typedData.primaryType shouldBe "TypedDataSign"
            Hash(typedData.signatureHash()) shouldBe Hash(expected)
        }

        test("serializes to eth_signTypedData_v4 JSON that hashes the same") {
            val typedData = ERC7739.typedDataSign(mail, appDomain, accountDomain)

            val fromJson = Kotlinx.DEFAULT.decodeFromString<EIP712TypedData>(Kotlinx.DEFAULT.encodeToString(typedData))

            fromJson.types.keys shouldBe setOf("EIP712Domain", "TypedDataSign", "Mail", "Person")
            Hash(fromJson.signatureHash()) shouldBe Hash(typedData.signatureHash())
        }

        test("unset account domain fields hash as empty and zero") {
            val partial = EIP712Domain(name = "Smart Account", verifyingContract = Address("0x1234567890123456789012345678901234567890"))
            val explicit = EIP712Domain(
                name = "Smart Account",
                version = "",
                chainId = BigInteger("0"),
                verifyingContract = Address("0x1234567890123456789012345678901234567890"),
                salt = Bytes(ByteArray(32)),
            )

            Hash(ERC7739.typedDataSign(mail, appDomain, partial).signatureHash()) shouldBe
                Hash(ERC7739.typedDataSign(mail, appDomain, explicit).signatureHash())
        }

        test("depends on the account") {
            val otherAccount = accountDomain.copy(verifyingContract = Address("0x0000000000000000000000000000000000000001"))

            Hash(ERC7739.typedDataSign(mail, appDomain, otherAccount).signatureHash()) shouldNotBe
                Hash(ERC7739.typedDataSign(mail, appDomain, accountDomain).signatureHash())
        }
    }

    context("contents description") {
        test("implicit mode when the contents type sorts first") {
            ERC7739.contentsDescription(mail) shouldBe mailType
        }

        test("explicit mode when a referenced type sorts before the contents type") {
            val order = Order(Asset(Address("0x1234567890123456789012345678901234567890"), BigInteger("5")), BigInteger("1"))

            ERC7739.contentsDescription(order) shouldBe
                "Asset(address token,uint256 amount)Order(Asset asset,uint256 nonce)Order"
        }

        test("contents type of a struct with no references") {
            ERC7739.contentsDescription(Asset(Address.ZERO, BigInteger("1"))) shouldBe "Asset(address token,uint256 amount)"
        }

        listOf("", "mail", "(Mail", "Ma il", "Mail,", "Mail)", "Ma\u0000il").forEach { name ->
            test("rejects contents type name '${name.replace("\u0000", "\\0")}'") {
                val struct = Named(name)

                shouldThrow<IllegalArgumentException> { ERC7739.contentsDescription(struct) }.message shouldContain "ERC-7739"
                shouldThrow<IllegalArgumentException> { ERC7739.typedDataSign(struct, appDomain, accountDomain) }
            }
        }

        test("accepts any other contents type name") {
            ERC7739.contentsDescription(Named("Exchange:Withdraw")) shouldBe "Exchange:Withdraw(uint256 value)"
        }
    }

    context("wrapped signature") {
        test("is signature ‖ app domain separator ‖ contents hash ‖ contents description ‖ uint16 length") {
            val signature = Bytes("0x" + "ab".repeat(65)).asByteArray()
            val separator = ByteArray(32) { 1 }
            val contentsHash = ByteArray(32) { 2 }
            // longer than 255 bytes, so the length has a non-zero high byte
            val description = "Long(" + "uint256 a,".repeat(30) + "uint256 b)"

            val wrapped = ERC7739.wrapSignature(signature, separator, contentsHash, description)

            wrapped.size shouldBe 65 + 32 + 32 + description.length + 2
            Bytes(wrapped.copyOfRange(0, 65)) shouldBe Bytes(signature)
            Bytes(wrapped.copyOfRange(65, 97)) shouldBe Bytes(separator)
            Bytes(wrapped.copyOfRange(97, 129)) shouldBe Bytes(contentsHash)
            wrapped.copyOfRange(129, 129 + description.length).decodeToString() shouldBe description
            val length = ((wrapped[wrapped.size - 2].toInt() and 0xff) shl 8) or (wrapped[wrapped.size - 1].toInt() and 0xff)
            length shouldBe description.length
            (description.length > 255) shouldBe true
        }

        test("length counts UTF-8 bytes") {
            val wrapped = ERC7739.wrapSignature(ByteArray(0), ByteArray(32), ByteArray(32), "É")

            wrapped.size shouldBe 64 + 2 + 2
            wrapped[wrapped.size - 1] shouldBe 2.toByte()
        }

        test("sign wraps the owner signature of the TypedDataSign hash") {
            val wrapped = ERC7739.sign(signer, mail, appDomain, accountDomain).asByteArray()

            val typedDataSign = ERC7739.typedDataSign(mail, appDomain, accountDomain)
            val ownerSignature = signer.signTypedData(typedDataSign)
            Bytes(wrapped.copyOfRange(0, 65)) shouldBe Bytes(ownerSignature.toByteArray())
            ownerSignature.recoverFromHash(typedDataSign.signatureHash()) shouldBe signer.address

            Bytes(wrapped.copyOfRange(65, 97)) shouldBe Bytes(appDomain.separator)
            Bytes(wrapped.copyOfRange(97, 129)) shouldBe Bytes(EIP712Codec.hashStruct(mail))
            wrapped.copyOfRange(129, wrapped.size - 2).decodeToString() shouldBe mailType
            wrapped.size shouldBe 129 + mailType.length + 2

            // an account checks the hash it is asked to validate against the app domain separator and contents
            val appHash = Hashing.keccak256(byteArrayOf(0x19, 0x01) + wrapped.copyOfRange(65, 129))
            Hash(appHash) shouldBe Hash(EIP712TypedData.from(mail, appDomain).signatureHash())
        }

        test("Signer extension is the same as ERC7739.sign") {
            signer.signERC7739(mail, appDomain, accountDomain) shouldBe ERC7739.sign(signer, mail, appDomain, accountDomain)
        }

        test("rejects separators and contents hashes that are not 32 bytes") {
            shouldThrow<IllegalArgumentException> { ERC7739.wrapSignature(ByteArray(65), ByteArray(31), ByteArray(32), "A(bool a)") }
            shouldThrow<IllegalArgumentException> { ERC7739.wrapSignature(ByteArray(65), ByteArray(32), ByteArray(33), "A(bool a)") }
        }

        test("rejects a contents description longer than a uint16 length") {
            shouldThrow<IllegalArgumentException> {
                ERC7739.wrapSignature(ByteArray(65), ByteArray(32), ByteArray(32), "A".repeat(65536))
            }.message shouldContain "at most 65535 bytes"

            ERC7739.wrapSignature(ByteArray(0), ByteArray(32), ByteArray(32), "A".repeat(65535)).size shouldBe 64 + 65535 + 2
        }
    }
})

private data class Asset(val token: Address, val amount: BigInteger) : ContractStruct {
    override val tuple: List<Any> = listOf(token, amount)
    override val abiType: AbiType.Struct<*>
        get() = ABI

    companion object {
        val ABI: AbiType.Struct<Asset> = AbiType.Struct(
            Asset::class,
            { Asset(it[0] as Address, it[1] as BigInteger) },
            AbiType.Struct.Field("token", AbiType.Address),
            AbiType.Struct.Field("amount", AbiType.UInt(256)),
        )
    }
}

private data class Order(val asset: Asset, val nonce: BigInteger) : ContractStruct {
    override val tuple: List<Any> = listOf(asset, nonce)
    override val abiType: AbiType.Struct<*>
        get() = ABI

    companion object {
        val ABI: AbiType.Struct<Order> = AbiType.Struct(
            Order::class,
            { Order(it[0] as Asset, it[1] as BigInteger) },
            AbiType.Struct.Field("asset", Asset.ABI),
            AbiType.Struct.Field("nonce", AbiType.UInt(256)),
        )
    }
}

/** A one-field struct with an arbitrary EIP-712 type name. */
private class Named(name: String) : ContractStruct {
    override val tuple: List<Any> = listOf(BigInteger("1"))
    override val abiType: AbiType.Struct<Named> = AbiType.Struct(
        Named::class,
        name,
        { throw UnsupportedOperationException() },
        AbiType.Struct.Field("value", AbiType.UInt(256)),
    )
}
