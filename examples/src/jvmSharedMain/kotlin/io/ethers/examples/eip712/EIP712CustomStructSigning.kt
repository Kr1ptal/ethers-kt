package io.ethers.examples.eip712

import io.ethers.abi.AbiType
import io.ethers.abi.ContractStruct
import io.ethers.abi.StructFactory
import io.ethers.abi.eip712.EIP712Codec
import io.ethers.abi.eip712.EIP712Domain
import io.ethers.abi.eip712.EIP712TypedData
import io.ethers.abi.eip712.signTypedData
import io.ethers.core.Kotlinx
import io.ethers.core.types.Address
import io.ethers.core.types.Bytes
import io.ethers.signers.PrivateKeySigner
import io.github.artificialpb.bignum.BigInteger

/**
 * A hand-written EIP-712 struct, for typed data that has no contract ABI to generate bindings from - e.g. an
 * off-chain order or an API request that is only ever signed.
 *
 * The EIP-712 type name is passed to [AbiType.Struct] explicitly, so it doesn't have to match the class name, or even
 * be a valid Solidity identifier. Without it, the simple name of the class is used.
 */
data class Withdraw(
    val destination: Address,
    val amount: BigInteger,
    val asset: String,
    val nonce: BigInteger,
) : ContractStruct {
    // values in the same order as the fields of "abi"
    override val tuple: List<Any> = listOf(destination, amount, asset, nonce)

    override val abiType: AbiType.Struct<*>
        get() = abi

    companion object : StructFactory<Withdraw> {
        override val abi: AbiType.Struct<Withdraw> = AbiType.Struct(
            Withdraw::class,
            "Exchange:Withdraw",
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

/**
 * Sign and verify EIP-712 typed data of a hand-written struct. Runs offline, no RPC connection is needed.
 */
fun main() {
    val signer = PrivateKeySigner("0x175d535f07e8dbaec0f02aaee4f74f86bbfe77511c0d2044eedb6914d0b231ab")

    val domain = EIP712Domain(
        name = "Exchange",
        version = "1",
        chainId = BigInteger.ONE,
        verifyingContract = Address("0x0000000000000068F116a894984e2DB1123eB395"),
    )

    val withdraw = Withdraw(
        destination = signer.address,
        amount = "1000000".toBigInteger(),
        asset = "USDC",
        nonce = "1757856850".toBigInteger(),
    )

    // "withdraw.toEIP712TypedData(domain)" is equivalent
    val typedData = EIP712TypedData.from(withdraw, domain)

    // "typedData.sign(signer)" is equivalent
    val signature = signer.signTypedData(typedData)
    val recovered = signature.recoverFromHash(typedData.signatureHash())

    println("Type: ${EIP712Codec.encodeType(withdraw)}")
    // the JSON accepted by "eth_signTypedData_v4"
    println("TypedData: " + Kotlinx.DEFAULT.encodeToString(typedData))
    println("Signature hash: ${Bytes(typedData.signatureHash())}")
    println("Signature: ${Bytes(signature.toByteArray())}")
    println("Signed by ${signer.address}, recovered $recovered")
}
