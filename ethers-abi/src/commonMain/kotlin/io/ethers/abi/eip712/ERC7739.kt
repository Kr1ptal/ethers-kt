package io.ethers.abi.eip712

import io.ethers.abi.AbiType
import io.ethers.abi.ContractStruct
import io.ethers.core.types.Address
import io.ethers.core.types.Bytes
import io.ethers.core.types.Signature
import io.ethers.signers.Signer
import io.github.artificialpb.bignum.bigIntegerOf
import kotlin.jvm.JvmStatic

/**
 * [ERC-7739](https://eips.ethereum.org/EIPS/eip-7739) readable typed signatures for smart accounts, `TypedDataSign`
 * workflow.
 *
 * A smart account validates an EIP-712 signature of its owner in `isValidSignature(hash, signature)`. Signing the app's
 * typed data directly would let the same owner signature be replayed on every account of that owner, so ERC-7739 has
 * the owner sign the app's [contents] nested in a `TypedDataSign` struct, which binds it to one account:
 *
 * ```
 * TypedDataSign(<contentsName> contents,string name,string version,uint256 chainId,address verifyingContract,bytes32 salt)
 * ```
 *
 * `name`, `version`, `chainId`, `verifyingContract` and `salt` are the account's ERC-5267 `eip712Domain()`, and the
 * struct is hashed under the app's domain. The wallet still shows the app's contents to the signer. The signature
 * passed to `isValidSignature` is the owner's signature wrapped with what the account needs to rebuild that hash:
 *
 * ```
 * originalSignature ‖ APP_DOMAIN_SEPARATOR ‖ hashStruct(contents) ‖ contentsDescription ‖ uint16(contentsDescription.length)
 * ```
 *
 * Usage:
 * ```kotlin
 * // the account's domain, as returned by its `eip712Domain()`
 * val accountDomain = EIP712Domain("Account", "1", chainId, accountAddress, Bytes(ByteArray(32)))
 * val wrapped = owner.signERC7739(order, appDomain, accountDomain) // or ERC7739.sign(owner, ...)
 * // pass `wrapped` as the signature, e.g. to `isValidSignature(EIP712TypedData.from(order, appDomain).signatureHash(), wrapped)`
 * ```
 * */
object ERC7739 {
    /**
     * The `TypedDataSign` primary type name.
     * */
    const val TYPED_DATA_SIGN = "TypedDataSign"

    private const val MAX_CONTENTS_DESCRIPTION_LENGTH = 0xFFFF

    /**
     * The typed data the account owner signs for [contents]: a `TypedDataSign` struct nesting [contents] and the
     * fields of [accountDomain], under [appDomain]. Its [EIP712TypedData.signatureHash] is
     * `keccak256(0x1901 ‖ APP_DOMAIN_SEPARATOR ‖ hashStruct(TypedDataSign))`. It serializes to `eth_signTypedData_v4`
     * JSON, so a wallet can sign it and still show the contents.
     *
     * Fields of [accountDomain] that are `null` are encoded as empty or zero, the way `eip712Domain()` returns unused
     * fields.
     *
     * @throws IllegalArgumentException if the contents type name is not allowed by ERC-7739, see [contentsDescription].
     * */
    @JvmStatic
    fun typedDataSign(contents: ContractStruct, appDomain: EIP712Domain, accountDomain: EIP712Domain): EIP712TypedData {
        validateContentsName(contents.abiType.name)
        return EIP712TypedData.from(TypedDataSign(contents, accountDomain), appDomain)
    }

    /**
     * The `contentsDescription` of the wrapped signature for [contents]: the `contentsType`, which is what follows the
     * `TypedDataSign(...)` root in its EIP-712 type encoding, i.e. the contents type and every type it references,
     * sorted by name.
     *
     * When `contentsType` starts with the contents type, this is `contentsType` alone (implicit mode). When a type the
     * contents references sorts before it, the contents type name is appended, `contentsType ‖ contentsName`
     * (explicit mode).
     *
     * @throws IllegalArgumentException if the contents type name is empty, starts with a lowercase letter or `(`, or
     * contains a comma, space, `)` or NUL, which ERC-7739 accounts reject.
     * */
    @JvmStatic
    fun contentsDescription(contents: ContractStruct): String {
        val contentsName = contents.abiType.name
        validateContentsName(contentsName)

        val typedDataSign = TypedDataSign(contents, EIP712Domain()).abiType
        val contentsType = EIP712Codec.encodeType(typedDataSign).substring(EIP712Codec.encodeRootType(typedDataSign).length)

        return if (contentsType.startsWith("$contentsName(")) contentsType else contentsType + contentsName
    }

    /**
     * Wrap [signature], the owner's signature of [typedDataSign] for [contents] under [appDomain], into the signature
     * passed to the account's `isValidSignature`.
     * */
    @JvmStatic
    fun wrapSignature(signature: Signature, contents: ContractStruct, appDomain: EIP712Domain): Bytes {
        return Bytes(
            wrapSignature(
                signature.toByteArray(),
                appDomain.separator,
                EIP712Codec.hashStruct(contents),
                contentsDescription(contents),
            ),
        )
    }

    /**
     * Wrap [signature] into `signature ‖ appDomainSeparator ‖ contentsHash ‖ contentsDescription ‖
     * uint16(contentsDescription.length)`, the length being the big-endian UTF-8 byte length of [contentsDescription].
     *
     * [signature] is not limited to 65-byte ECDSA signatures: an account whose owner is itself a contract may expect
     * another format.
     *
     * @throws IllegalArgumentException if [appDomainSeparator] or [contentsHash] is not 32 bytes, or
     * [contentsDescription] is longer than 65535 bytes.
     * */
    @JvmStatic
    fun wrapSignature(
        signature: ByteArray,
        appDomainSeparator: ByteArray,
        contentsHash: ByteArray,
        contentsDescription: String,
    ): ByteArray {
        require(appDomainSeparator.size == 32) { "App domain separator must be 32 bytes, got ${appDomainSeparator.size}" }
        require(contentsHash.size == 32) { "Contents hash must be 32 bytes, got ${contentsHash.size}" }

        val description = contentsDescription.encodeToByteArray()
        require(description.size <= MAX_CONTENTS_DESCRIPTION_LENGTH) {
            "Contents description must be at most $MAX_CONTENTS_DESCRIPTION_LENGTH bytes, got ${description.size}"
        }

        val ret = ByteArray(signature.size + 64 + description.size + 2)
        var offset = 0
        signature.copyInto(ret, offset)
        offset += signature.size
        appDomainSeparator.copyInto(ret, offset)
        offset += 32
        contentsHash.copyInto(ret, offset)
        offset += 32
        description.copyInto(ret, offset)
        offset += description.size
        ret[offset] = (description.size ushr 8).toByte()
        ret[offset + 1] = description.size.toByte()
        return ret
    }

    /**
     * Sign [contents] for the smart account with [accountDomain] as its owner [signer], and return the wrapped
     * signature for the account's `isValidSignature`. The hash the account is asked to validate is
     * `EIP712TypedData.from(contents, appDomain).signatureHash()`.
     * */
    @JvmStatic
    fun sign(signer: Signer, contents: ContractStruct, appDomain: EIP712Domain, accountDomain: EIP712Domain): Bytes {
        val signature = signer.signTypedData(typedDataSign(contents, appDomain, accountDomain))
        return wrapSignature(signature, contents, appDomain)
    }

    private fun validateContentsName(name: String) {
        require(name.isNotEmpty()) { "ERC-7739 contents type name must not be empty" }
        require(name[0] !in 'a'..'z' && name[0] != '(') {
            "ERC-7739 contents type name must not start with a lowercase letter or '(': '$name'"
        }
        require(name.none { it == ',' || it == ' ' || it == ')' || it == '\u0000' }) {
            "ERC-7739 contents type name must not contain ',', ' ', ')' or NUL: '$name'"
        }
    }

    /**
     * `TypedDataSign` struct for [contents]. Its ABI type depends on the contents type, so it is built per instance.
     * */
    private class TypedDataSign(contents: ContractStruct, accountDomain: EIP712Domain) : ContractStruct {
        override val tuple: List<Any> = listOf(
            contents,
            accountDomain.name ?: "",
            accountDomain.version ?: "",
            accountDomain.chainId ?: bigIntegerOf(0),
            accountDomain.verifyingContract ?: Address.ZERO,
            accountDomain.salt ?: Bytes(ByteArray(32)),
        )

        override val abiType: AbiType.Struct<TypedDataSign> = AbiType.Struct(
            TypedDataSign::class,
            TYPED_DATA_SIGN,
            { throw UnsupportedOperationException("TypedDataSign cannot be decoded") },
            AbiType.Struct.Field("contents", contents.abiType),
            AbiType.Struct.Field("name", AbiType.String),
            AbiType.Struct.Field("version", AbiType.String),
            AbiType.Struct.Field("chainId", AbiType.UInt(256)),
            AbiType.Struct.Field("verifyingContract", AbiType.Address),
            AbiType.Struct.Field("salt", AbiType.FixedBytes(32)),
        )
    }
}

/**
 * Sign [contents] per ERC-7739 as the owner of the smart account with [accountDomain], and return the wrapped signature
 * for the account's `isValidSignature`. Same as [ERC7739.sign].
 * */
fun Signer.signERC7739(contents: ContractStruct, appDomain: EIP712Domain, accountDomain: EIP712Domain): Bytes {
    return ERC7739.sign(this, contents, appDomain, accountDomain)
}
