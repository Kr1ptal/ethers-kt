package io.ethers.abigen

import io.ethers.abi.AbiCodec
import io.ethers.abi.AbiType
import io.ethers.abi.ContractStruct
import io.ethers.abi.StructFactory
import io.ethers.abi.eip712.EIP712Codec
import io.ethers.abi.eip712.EIP712Domain
import io.ethers.abi.eip712.EIP712TypedData
import io.ethers.abigen.gen.Groups
import io.ethers.abigen.gen.Keywords
import io.ethers.abigen.gen.Mail
import io.ethers.abigen.gen.Order
import io.ethers.abigen.gen.PolymarketClobAuth
import io.ethers.abigen.gen.PolymarketOrders
import io.ethers.abigen.gen.Position
import io.ethers.core.Kotlinx
import io.ethers.core.types.Address
import io.ethers.core.types.Bytes
import io.ethers.core.types.Hash
import io.ethers.crypto.Hashing
import io.github.artificialpb.bignum.BigInteger
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * Exercises the structs generated from the EIP-712 type definitions in `src/jvmSharedTest/resources/eip712` by
 * `generateContractWrappers`, on every target the project supports.
 * */
class GeneratedEIP712TypesKmpTest : FunSpec({
    val maker = Address("0x7c3db9b22b2a1d8a7bc7a1d4e4d8c4a1f3a5d6e7")
    val signer = Address("0x1111111111111111111111111111111111111111")
    val metadata = Bytes("0x" + "ab".repeat(32))
    val builder = Bytes("0x" + "cd".repeat(32))

    val order = PolymarketOrders.Order(
        salt = BigInteger("479249096354"),
        maker = maker,
        signer = signer,
        tokenId = BigInteger("71321045679252212594626385532706912750332728571942532289631379312455583992563"),
        makerAmount = BigInteger("100000000"),
        takerAmount = BigInteger("50000000"),
        side = BigInteger("0"),
        signatureType = BigInteger("1"),
        timestamp = BigInteger("1764979200"),
        metadata = metadata,
        builder = builder,
    )

    val polymarketDomain = EIP712Domain(
        name = "Polymarket CTF Exchange",
        version = "2",
        chainId = BigInteger("137"),
        verifyingContract = Address("0x4bfb41d5b3570defd03c39a9a4d8de6bd8b8982e"),
    )

    context("Polymarket Order") {
        test("type hash equals ORDER_TYPEHASH of ctf-exchange-v2") {
            Hash(EIP712Codec.typeHash(order)) shouldBe
                Hash("0xbb86318a2138f5fa8ae32fbe8e659f8fcf13cc6ae4014a707893055433818589")
        }

        test("struct name is the EIP-712 type name") {
            PolymarketOrders.Order.abi.name shouldBe "Order"
        }

        test("matches a hand-written ContractStruct") {
            val handWritten = HandWrittenOrder(order.tuple)

            EIP712Codec.encodeType(order) shouldBe EIP712Codec.encodeType(handWritten)
            Hash(EIP712Codec.typeHash(order)) shouldBe Hash(EIP712Codec.typeHash(handWritten))
            Hash(EIP712Codec.hashStruct(order)) shouldBe Hash(EIP712Codec.hashStruct(handWritten))
            Hash(EIP712TypedData.from(order, polymarketDomain).signatureHash()) shouldBe
                Hash(EIP712TypedData.from(handWritten, polymarketDomain).signatureHash())
        }

        test("round-trips through the ABI codec") {
            val encoded = AbiCodec.encode(PolymarketOrders.Order.abi, order)

            AbiCodec.decode(PolymarketOrders.Order.abi, encoded) shouldBe order
        }

        test("matches the map-based typed data") {
            val typedData = typedDataFromJson(
                """
                {
                  "primaryType": "Order",
                  "types": {
                    "EIP712Domain": [
                      {"name":"name","type":"string"},{"name":"version","type":"string"},
                      {"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}
                    ],
                    "Order": [
                      {"name":"salt","type":"uint256"},{"name":"maker","type":"address"},
                      {"name":"signer","type":"address"},{"name":"tokenId","type":"uint256"},
                      {"name":"makerAmount","type":"uint256"},{"name":"takerAmount","type":"uint256"},
                      {"name":"side","type":"uint8"},{"name":"signatureType","type":"uint8"},
                      {"name":"timestamp","type":"uint256"},{"name":"metadata","type":"bytes32"},
                      {"name":"builder","type":"bytes32"}
                    ]
                  },
                  "domain": {
                    "name": "Polymarket CTF Exchange",
                    "version": "2",
                    "chainId": 137,
                    "verifyingContract": "0x4bfb41d5b3570defd03c39a9a4d8de6bd8b8982e"
                  },
                  "message": {
                    "salt": "479249096354",
                    "maker": "$maker",
                    "signer": "$signer",
                    "tokenId": "71321045679252212594626385532706912750332728571942532289631379312455583992563",
                    "makerAmount": "100000000",
                    "takerAmount": "50000000",
                    "side": "0",
                    "signatureType": "1",
                    "timestamp": "1764979200",
                    "metadata": "$metadata",
                    "builder": "$builder"
                  }
                }
                """,
            )

            Hash(EIP712Codec.hashStruct(order)) shouldBe Hash(EIP712Codec.hashStruct(typedData))
            Hash(EIP712TypedData.from(order, polymarketDomain).signatureHash()) shouldBe Hash(typedData.signatureHash())
        }
    }

    context("ERC-7739 TypedDataSign") {
        val typedDataSign = PolymarketOrders.TypedDataSign(
            contents = order,
            name = "Polymarket CTF Exchange",
            version = "2",
            chainId = BigInteger("137"),
            verifyingContract = Address("0x4bfb41d5b3570defd03c39a9a4d8de6bd8b8982e"),
            salt = Bytes(ByteArray(32)),
        )

        test("encodeType appends the referenced Order type") {
            EIP712Codec.encodeType(typedDataSign) shouldBe
                "TypedDataSign(Order contents,string name,string version,uint256 chainId,address verifyingContract," +
                "bytes32 salt)Order(uint256 salt,address maker,address signer,uint256 tokenId,uint256 makerAmount," +
                "uint256 takerAmount,uint8 side,uint8 signatureType,uint256 timestamp,bytes32 metadata," +
                "bytes32 builder)"
        }

        test("nested field reuses the Order class") {
            PolymarketOrders.TypedDataSign.abi.fields[0].type shouldBe PolymarketOrders.Order.abi
        }

        test("type hash is the keccak of encodeType") {
            Hash(EIP712Codec.typeHash(typedDataSign)) shouldBe
                Hash(Hashing.keccak256(EIP712Codec.encodeType(typedDataSign).encodeToByteArray()))
        }

        test("matches the map-based typed data") {
            val typedData = EIP712TypedData(
                primaryType = "TypedDataSign",
                types = EIP712Codec.toTypeMap(typedDataSign),
                message = EIP712Codec.toMessage(typedDataSign),
                domain = polymarketDomain,
            )

            Hash(EIP712Codec.hashStruct(typedDataSign)) shouldBe Hash(EIP712Codec.hashStruct(typedData))
        }
    }

    context("Polymarket ClobAuth") {
        val clobAuth = PolymarketClobAuth.ClobAuth(
            address = maker,
            timestamp = "1764979200",
            nonce = BigInteger("0"),
            message = "This message attests that I control the given wallet",
        )

        test("field named address keeps its EIP-712 name") {
            EIP712Codec.encodeType(clobAuth) shouldBe "ClobAuth(address address,string timestamp,uint256 nonce,string message)"
            clobAuth.address shouldBe maker
        }

        test("type hash is the keccak of encodeType") {
            Hash(EIP712Codec.typeHash(clobAuth)) shouldBe
                Hash(Hashing.keccak256("ClobAuth(address address,string timestamp,uint256 nonce,string message)".encodeToByteArray()))
        }
    }

    context("EIP-712 specification example") {
        val mail = Mail.Mail(
            from = Mail.Person(name = "Cow", wallet = Address("0xCD2a3d9F938E13CD947Ec05AbC7FE734Df8DD826")),
            to = Mail.Person(name = "Bob", wallet = Address("0xbBbBBBBbbBBBbbbBbbBbbbbBBbBbbbbBbBbbBBbB")),
            contents = "Hello, Bob!",
        )
        val domain = EIP712Domain(
            name = "Ether Mail",
            version = "1",
            chainId = BigInteger("1"),
            verifyingContract = Address("0xCcCCccccCCCCcCCCCCCcCcCccCcCCCcCcccccccC"),
        )

        // the struct named like its wrapper object resolves its sibling `Person` despite the shadowing
        test("type hash matches the specification") {
            EIP712Codec.encodeType(mail) shouldBe "Mail(Person from,Person to,string contents)Person(string name,address wallet)"
            Hash(EIP712Codec.typeHash(mail)) shouldBe
                Hash("0xa0cedeb2dc280ba39b857546d74f5549c3a1d7bdc2dd96bf881f76108e23dac2")
        }

        test("signature hash matches the specification") {
            Hash(EIP712TypedData.from(mail, domain).signatureHash()) shouldBe
                Hash("0xbe609aee343fb3c4b28e1df9e632fca64fcfaede20f02e86244efddf30957bd2")
        }
    }

    context("arrays of nested structs") {
        val alice = Groups.Member(name = "alice", account = maker)
        val bob = Groups.Member(name = "bob", account = signer)
        val group = Groups.Group(
            title = "council",
            members = listOf(alice, bob, alice),
            leaders = listOf(bob, alice),
            rotations = listOf(listOf(alice), listOf(bob, alice)),
            scores = listOf(BigInteger("1"), BigInteger("115792089237316195423570985008687907853269984665640564039457584007913129639935")),
            tags = listOf(metadata, builder, metadata),
        )
        val domain = EIP712Domain(name = "Groups", chainId = BigInteger("1"))

        test("encodeType covers dynamic and fixed arrays") {
            EIP712Codec.encodeType(group) shouldBe
                "Group(string title,Member[] members,Member[2] leaders,Member[][2] rotations,uint256[] scores," +
                "bytes32[3] tags)Member(string name,address account)"
        }

        test("matches the map-based typed data parsed from the same JSON") {
            val typedData = typedDataFromJson(
                """
                {
                  "primaryType": "Group",
                  "types": {
                    "EIP712Domain": [{"name":"name","type":"string"},{"name":"chainId","type":"uint256"}],
                    "Group": [
                      {"name":"title","type":"string"},{"name":"members","type":"Member[]"},
                      {"name":"leaders","type":"Member[2]"},{"name":"rotations","type":"Member[][2]"},
                      {"name":"scores","type":"uint256[]"},{"name":"tags","type":"bytes32[3]"}
                    ],
                    "Member": [{"name":"name","type":"string"},{"name":"account","type":"address"}]
                  },
                  "domain": {"name": "Groups", "chainId": 1},
                  "message": {
                    "title": "council",
                    "members": [
                      {"name":"alice","account":"$maker"},{"name":"bob","account":"$signer"},
                      {"name":"alice","account":"$maker"}
                    ],
                    "leaders": [{"name":"bob","account":"$signer"},{"name":"alice","account":"$maker"}],
                    "rotations": [
                      [{"name":"alice","account":"$maker"}],
                      [{"name":"bob","account":"$signer"},{"name":"alice","account":"$maker"}]
                    ],
                    "scores": ["1", "115792089237316195423570985008687907853269984665640564039457584007913129639935"],
                    "tags": ["$metadata", "$builder", "$metadata"]
                  }
                }
                """,
            )

            Hash(EIP712Codec.hashStruct(group)) shouldBe Hash(EIP712Codec.hashStruct(typedData))
            Hash(EIP712TypedData.from(group, domain).signatureHash()) shouldBe Hash(typedData.signatureHash())
        }

        test("round-trips through the ABI codec") {
            val encoded = AbiCodec.encode(Groups.Group.abi, group)

            AbiCodec.decode(Groups.Group.abi, encoded) shouldBe group
        }
    }

    context("names clashing with Kotlin keywords and ContractStruct members") {
        val nested = Keywords.classStruct(`in` = maker)
        val keywords = Keywords.Keywords(
            `class` = BigInteger("10"),
            `object` = "obj",
            `fun` = true,
            _tuple = Bytes("0x1234"),
            _abiType = BigInteger("-5"),
            nested = nested,
        )

        test("EIP-712 names stay the declared ones") {
            EIP712Codec.encodeType(keywords) shouldBe
                "Keywords(uint256 class,string object,bool fun,bytes tuple,int64 abiType,class nested)class(address in)"
            Keywords.classStruct.abi.name shouldBe "class"
        }

        test("renamed fields still back the tuple and ContractStruct members") {
            keywords.tuple shouldBe listOf(BigInteger("10"), "obj", true, Bytes("0x1234"), BigInteger("-5"), nested)
            keywords.abiType shouldBe Keywords.Keywords.abi
        }

        test("round-trips through the ABI codec") {
            AbiCodec.decode(Keywords.Keywords.abi, AbiCodec.encode(Keywords.Keywords.abi, keywords)) shouldBe keywords
        }
    }

    context("struct named like its wrapper") {
        test("Order.Order generates and hashes") {
            val struct = Order.Order(maker = maker, amount = BigInteger("10"))

            EIP712Codec.encodeType(struct) shouldBe "Order(address maker,uint256 amount)"
            Order.Order.fromTuple(struct.tuple) shouldBe struct
        }

        // regression: the ABI path shared the bug, a nested struct named like its contract did not compile
        test("ABI struct named like its contract") {
            val position = Position.Position(
                owner = maker,
                legs = listOf(Position.Leg(market = BigInteger("1"), size = BigInteger("-3"))),
            )

            AbiCodec.decode(Position.Position.abi, AbiCodec.encode(Position.Position.abi, position)) shouldBe position
            Position.FUNCTION_OPEN.decodeCall(Position.FUNCTION_OPEN.encodeCall(listOf(position))) shouldBe listOf(position)
        }
    }
})

private fun typedDataFromJson(json: String): EIP712TypedData = Kotlinx.DEFAULT.decodeFromString(json.trimIndent())

/**
 * Polymarket `Order` written by hand, the way consumers had to before EIP-712 type generation.
 * */
private class HandWrittenOrder(override val tuple: List<Any>) : ContractStruct {
    override val abiType: AbiType.Struct<HandWrittenOrder>
        get() = abi

    companion object : StructFactory<HandWrittenOrder> {
        override val abi: AbiType.Struct<HandWrittenOrder> = AbiType.Struct(
            HandWrittenOrder::class,
            "Order",
            ::fromTuple,
            AbiType.Struct.Field("salt", AbiType.UInt(256)),
            AbiType.Struct.Field("maker", AbiType.Address),
            AbiType.Struct.Field("signer", AbiType.Address),
            AbiType.Struct.Field("tokenId", AbiType.UInt(256)),
            AbiType.Struct.Field("makerAmount", AbiType.UInt(256)),
            AbiType.Struct.Field("takerAmount", AbiType.UInt(256)),
            AbiType.Struct.Field("side", AbiType.UInt(8)),
            AbiType.Struct.Field("signatureType", AbiType.UInt(8)),
            AbiType.Struct.Field("timestamp", AbiType.UInt(256)),
            AbiType.Struct.Field("metadata", AbiType.FixedBytes(32)),
            AbiType.Struct.Field("builder", AbiType.FixedBytes(32)),
        )

        override fun fromTuple(data: List<Any>): HandWrittenOrder = HandWrittenOrder(data)
    }
}
