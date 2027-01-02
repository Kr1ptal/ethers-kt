package io.ethers.ens

import io.ethers.abi.AbiCodec
import io.ethers.abi.AbiType
import io.ethers.abi.error.RevertError
import io.ethers.core.Kotlinx
import io.ethers.core.types.Address
import io.ethers.core.types.Bytes
import io.ethers.core.types.CallRequest
import io.ethers.providers.Provider
import io.ethers.providers.RpcError
import io.github.artificialpb.bignum.bigIntegerOf
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import io.ktor.client.HttpClient as KtorHttpClient

private val RESOLVER = Address("0x231b0Ee14048e9dCcD1d247744d114a4EB5E8E63")
private val MIRROR = Address("0x394D8EB4a4fDF599384DeAb25F31d111d755c398")
private val VITALIK = Address("0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045")
private val NICK = Address("0xb8c2C29ee19D8307cb7255e1Cd9CbDE883A267d5")
private const val VITALIK_REVERSE = "d8da6bf26964af9d7eed9e03e53415d37aa96045.addr.reverse"

private val CALLBACK = Bytes("0xef46c0b8")
private val BATCH_TYPE = AbiType.Tuple(List::class, { it }, listOf(AbiType.Address, AbiType.Array(AbiType.String), AbiType.Bytes))

private fun resolver(client: FakeJsonRpcClient, http: KtorHttpClient? = null, lookupLimit: Int = 4): EnsResolver {
    val provider = Provider(client, 1L)
    return if (http == null) EnsResolver(provider, lookupLimit) else EnsResolver(provider, lookupLimit, http)
}

private fun FakeJsonRpcClient.call(index: Int) = requests[index].params[0] as CallRequest

/** The name and the call for its resolver, which request [index] passes to the Universal Resolver. */
private fun FakeJsonRpcClient.resolveArgs(index: Int): List<Any> {
    call(index).to shouldBe UNIVERSAL_RESOLVER
    return UniversalResolver.FUNCTION_RESOLVE.decodeCall(call(index).data!!)
}

private fun offchainLookup(urls: List<String>, callData: Bytes, extraData: String, sender: Address = UNIVERSAL_RESOLVER): Bytes {
    return ExtendedResolver.OffchainLookup.abi.encodeCall(listOf(sender, urls, callData, CALLBACK, Bytes(extraData)))
}

private fun batch(vararg requests: Triple<Address, List<String>, Bytes>): Bytes {
    val encoded = AbiCodec.encode(AbiType.Array(BATCH_TYPE), requests.map { it.toList() })
    return Bytes(BatchGateway.FUNCTION_QUERY.selector.asByteArray() + encoded)
}

/** The gateway response that callback request [index] passes to the Universal Resolver. */
private fun FakeJsonRpcClient.callbackArgs(index: Int): List<Any> {
    call(index).to shouldBe UNIVERSAL_RESOLVER
    val data = call(index).data!!
    data.startsWith(CALLBACK) shouldBe true
    return AbiCodec.decodeWithPrefix(4, listOf(AbiType.Bytes, AbiType.Bytes), data.asByteArray())
}

private fun batchResponse(data: Any): List<Any> = BatchGateway.FUNCTION_QUERY.decodeResponse(data as Bytes)

/** An HTTP client that records each request, and answers it with the status and data of [respond]. */
private class Gateway(private val respond: (HttpRequestData) -> Pair<HttpStatusCode, String>) {
    val requests = ArrayList<HttpRequestData>()
    val client = KtorHttpClient(
        MockEngine { request ->
            requests.add(request)
            val (status, data) = respond(request)
            respond("""{"data":"$data"}""", status)
        },
    )
}

/** Covers resolution through the Universal Resolver, which is used on mainnet and Sepolia. */
class EnsResolverUniversalResolverTest : FunSpec({
    context("records") {
        test("an address resolves with one call, for the normalized name") {
            val client = FakeJsonRpcClient().enqueueAddressResolution(RESOLVER, VITALIK)

            resolver(client).resolveAddress("VITALIK.eth").send().unwrap() shouldBe VITALIK

            client.requests.size shouldBe 1
            client.resolveArgs(0) shouldBe listOf(
                NameHash.dnsEncode("vitalik.eth"),
                ExtendedResolver.FUNCTION_ADDR.encodeCall(listOf(Bytes(NameHash.nameHash("vitalik.eth")))),
            )
        }

        test("a text record resolves with one call") {
            val client = FakeJsonRpcClient().enqueueResolution(RESOLVER, abiString("value"))

            resolver(client).resolveText("vitalik.eth", "key").send().unwrap() shouldBe "value"

            client.requests.size shouldBe 1
            client.resolveArgs(0) shouldBe listOf(
                NameHash.dnsEncode("vitalik.eth"),
                ExtendedResolver.FUNCTION_TEXT.encodeCall(listOf(Bytes(NameHash.nameHash("vitalik.eth")), "key")),
            )
        }

        test("a label longer than a DNS label resolves") {
            val name = "a".repeat(255) + ".eth"
            val client = FakeJsonRpcClient().enqueueAddressResolution(RESOLVER, VITALIK)

            resolver(client).resolveAddress(name).send().unwrap() shouldBe VITALIK

            val dnsName = (client.resolveArgs(0)[0] as Bytes).asByteArray()
            dnsName.size shouldBe 1 + 255 + 1 + 3 + 1
            dnsName[0] shouldBe 255.toByte()
        }

        test("a label that cannot be encoded is rejected without a call") {
            val client = FakeJsonRpcClient()

            resolver(client).resolveAddress("a".repeat(256) + ".eth").send().unwrapError()
                .shouldBeInstanceOf<EnsResolver.Error.Normalisation>()
            client.requests.size shouldBe 0
        }
    }

    context("reverse resolution") {
        test("the name is verified by resolving it forward, and may not be normalized") {
            val client = FakeJsonRpcClient()
                .enqueueResolution(RESOLVER, abiString("Vitalik.eth"))
                .enqueueAddressResolution(RESOLVER, VITALIK)

            resolver(client).resolveEnsName(VITALIK).send().unwrap() shouldBe "Vitalik.eth"

            client.requests.size shouldBe 2
            client.resolveArgs(0)[0] shouldBe NameHash.dnsEncode(VITALIK_REVERSE)
            client.resolveArgs(1)[0] shouldBe NameHash.dnsEncode("vitalik.eth")
        }

        test("a name of another address is rejected") {
            val client = FakeJsonRpcClient()
                .enqueueResolution(RESOLVER, abiString("nick.eth"))
                .enqueueAddressResolution(RESOLVER, NICK)

            resolver(client).resolveEnsName(VITALIK).send().unwrapError()
                .shouldBeInstanceOf<EnsResolver.Error.IncorrectOwner>()
        }

        test("an address without a name") {
            val client = FakeJsonRpcClient().enqueueResolution(RESOLVER, abiString(""))

            resolver(client).resolveEnsName(VITALIK).send().unwrapError() shouldBe EnsResolver.Error.EnsNameInvalid
        }
    }

    context("avatar of an address") {
        test("is the text record of the reverse name") {
            val client = FakeJsonRpcClient().enqueueResolution(RESOLVER, abiString("https://example.com/a.png"))

            resolver(client).resolveAvatar(VITALIK).send().unwrap() shouldBe "https://example.com/a.png"

            client.resolveArgs(0) shouldBe listOf(
                NameHash.dnsEncode(VITALIK_REVERSE),
                ExtendedResolver.FUNCTION_TEXT.encodeCall(listOf(Bytes(NameHash.nameHash(VITALIK_REVERSE)), "avatar")),
            )
        }

        test("is the avatar of its name if the reverse resolver has no text records") {
            val client = FakeJsonRpcClient()
                .enqueueRevert(UniversalResolver.UnsupportedResolverProfile.abi.encodeCall(listOf(Bytes("0x59d1d43c"))))
                .enqueueResolution(RESOLVER, abiString("vitalik.eth"))
                .enqueueAddressResolution(RESOLVER, VITALIK)
                .enqueueResolution(RESOLVER, abiString("https://example.com/a.png"))

            resolver(client).resolveAvatar(VITALIK).send().unwrap() shouldBe "https://example.com/a.png"
            client.requests.size shouldBe 4
        }

        test("fails for an address without a name") {
            val client = FakeJsonRpcClient()
                .enqueueResolution(RESOLVER, abiString(""))
                .enqueueResolution(RESOLVER, abiString(""))

            resolver(client).resolveAvatar(VITALIK).send().unwrapError()
                .shouldBeInstanceOf<EnsResolver.Error.FailedToResolve>()
        }
    }

    context("errors") {
        test("no resolver") {
            val client = FakeJsonRpcClient()
                .enqueueRevert(UniversalResolver.ResolverNotFound.abi.encodeCall(listOf(Bytes("0x00"))))

            resolver(client).resolveAddress("name.eth").send().unwrapError() shouldBe EnsResolver.Error.UnknownResolver
            client.requests.size shouldBe 1
        }

        test("a resolver without code") {
            val client = FakeJsonRpcClient()
                .enqueueRevert(UniversalResolver.ResolverNotContract.abi.encodeCall(listOf(Bytes("0x00"), RESOLVER)))

            resolver(client).resolveAddress("name.eth").send().unwrapError() shouldBe
                EnsResolver.Error.UnsupportedSelector(RESOLVER, "0x3b3b57de")
        }

        test("an unsupported selector names the resolver behind the one for ENSv1 names") {
            val client = FakeJsonRpcClient()
                .enqueueRevert(UniversalResolver.UnsupportedResolverProfile.abi.encodeCall(listOf(Bytes("0x59d1d43c"))))
                .enqueue("eth_call", "\"${UniversalResolver.FUNCTION_FIND_RESOLVER.encodeResponse(listOf(MIRROR, Bytes(ByteArray(32)), bigIntegerOf(0)))}\"")
                .enqueue("eth_call", "\"${ExtendedResolver.FUNCTION_GET_RESOLVER.encodeResponse(listOf(RESOLVER, false))}\"")

            resolver(client).resolveText("name.eth", "key").send().unwrapError() shouldBe
                EnsResolver.Error.UnsupportedSelector(RESOLVER, "0x59d1d43c")
            client.call(2).to shouldBe MIRROR
        }

        test("an empty response is an unsupported selector") {
            // the resolver has no `getResolver` function, so it is the one that is reported
            val client = FakeJsonRpcClient().enqueueResolution(RESOLVER, Bytes(ByteArray(0))).enqueueRevert(Bytes(ByteArray(0)))

            resolver(client).resolveText("name.eth", "key").send().unwrapError() shouldBe
                EnsResolver.Error.UnsupportedSelector(RESOLVER, "0x59d1d43c")
        }

        test("the zero address is not a resolved address") {
            val client = FakeJsonRpcClient().enqueueAddressResolution(RESOLVER, Address.ZERO).enqueueRevert(Bytes(ByteArray(0)))

            resolver(client).resolveAddress("name.eth").send().unwrapError() shouldBe
                EnsResolver.Error.UnknownEnsName(RESOLVER, Bytes(NameHash.nameHash("name.eth")).toString())
        }

        test("an error of the resolver is kept as the cause") {
            val revert = RevertError.FUNCTION.encodeCall(listOf("reason"))
            val client = FakeJsonRpcClient().enqueueRevert(UniversalResolver.ResolverError.abi.encodeCall(listOf(revert)))

            val error = resolver(client).resolveAddress("name.eth").send().unwrapError()
            error.shouldBeInstanceOf<EnsResolver.Error.FailedToResolve>().error shouldBe RevertError("reason")
        }

        test("a failed RPC call is kept as the cause") {
            val error = resolver(FakeJsonRpcClient()).resolveAddress("name.eth").send().unwrapError()
            error.shouldBeInstanceOf<EnsResolver.Error.FailedToResolve>().error.shouldBeInstanceOf<RpcError>()
        }

        test("a record that cannot be decoded") {
            val client = FakeJsonRpcClient().enqueueResolution(RESOLVER, Bytes("0x1234"))

            resolver(client).resolveText("name.eth", "key").send().unwrapError()
                .shouldBeInstanceOf<EnsResolver.Error.FailedToResolve>()
        }
    }

    context("an ENSv1 name without a resolver, below a name whose resolver has no wildcard support") {
        val unreachable = UniversalResolver.ResolverError.abi.encodeCall(
            listOf(ExtendedResolver.UnreachableName.abi.encodeCall(listOf(Bytes("0x00")))),
        )

        fun client() = FakeJsonRpcClient()
            .enqueueRevert(unreachable)
            .enqueue("eth_call", "\"${abiWord(Address.ZERO)}\"")
            .enqueue("eth_call", "\"${abiWord(RESOLVER)}\"")

        test("has no address") {
            resolver(client()).resolveAddress("sub.name.eth").send().unwrapError() shouldBe
                EnsResolver.Error.UnknownEnsName(RESOLVER, Bytes(NameHash.nameHash("sub.name.eth")).toString())
        }

        test("has an empty text record") {
            resolver(client()).resolveText("sub.name.eth", "key").send().unwrap() shouldBe ""
        }

        test("is an unsupported selector if the name has a resolver, which is not a contract") {
            val client = FakeJsonRpcClient().enqueueRevert(unreachable).enqueue("eth_call", "\"${abiWord(RESOLVER)}\"")

            resolver(client).resolveAddress("sub.name.eth").send().unwrapError() shouldBe
                EnsResolver.Error.UnsupportedSelector(RESOLVER, "0x3b3b57de")
        }
    }

    context("offchain") {
        val batchUrls = listOf("https://batch.example", "x-batch-gateway:true")
        val resolved = universalResolverResult(RESOLVER, Bytes(abiWord(VITALIK)))

        test("a batch is executed locally, and sent to the gateways of the resolver") {
            val gateway = Gateway { HttpStatusCode.OK to "0xaabb" }
            val query = batch(Triple(RESOLVER, listOf("https://gateway.example/{sender}/{data}"), Bytes("0x1234")))
            val client = FakeJsonRpcClient()
                .enqueueRevert(offchainLookup(batchUrls, query, "0x77"))
                .enqueue("eth_call", resolved)

            resolver(client, gateway.client).resolveAddress("name.eth").send().unwrap() shouldBe VITALIK

            gateway.requests.map { it.url.toString() } shouldBe listOf("https://gateway.example/$RESOLVER/0x1234")
            val (response, extraData) = client.callbackArgs(1)
            extraData shouldBe Bytes("0x77")
            batchResponse(response) shouldBe listOf(listOf(false), listOf(Bytes("0xaabb")))
        }

        test("a batch inside a batch is executed locally too") {
            val gateway = Gateway { HttpStatusCode.OK to "0xaabb" }
            val inner = batch(Triple(RESOLVER, listOf("https://gateway.example/{sender}/{data}"), Bytes("0x1234")))
            val client = FakeJsonRpcClient()
                .enqueueRevert(offchainLookup(batchUrls, batch(Triple(MIRROR, batchUrls, inner)), "0x77"))
                .enqueue("eth_call", resolved)

            resolver(client, gateway.client).resolveAddress("name.eth").send().unwrap() shouldBe VITALIK

            gateway.requests.size shouldBe 1
            val (failures, responses) = batchResponse(client.callbackArgs(1)[0])
            failures shouldBe listOf(false)
            batchResponse((responses as List<*>)[0]!!) shouldBe listOf(listOf(false), listOf(Bytes("0xaabb")))
        }

        test("batches nested above the limit are not executed") {
            val gateway = Gateway { HttpStatusCode.OK to "0xaabb" }
            var query = batch(Triple(RESOLVER, listOf("https://gateway.example/{sender}/{data}"), Bytes("0x1234")))
            repeat(5) { query = batch(Triple(MIRROR, batchUrls, query)) }
            val client = FakeJsonRpcClient()
                .enqueueRevert(offchainLookup(batchUrls, query, "0x77"))
                .enqueueRevert(Bytes("0x12345678"))

            resolver(client, gateway.client).resolveAddress("name.eth").send().unwrapError() shouldBe
                EnsResolver.Error.CcipLookupLimit
            gateway.requests.size shouldBe 0
        }

        test("a failed request is passed to the contract, and reported if the contract cannot continue") {
            val gateway = Gateway { HttpStatusCode.NotFound to "0x" }
            val query = batch(Triple(RESOLVER, listOf("https://gateway.example/{sender}/{data}"), Bytes("0x1234")))
            val client = FakeJsonRpcClient()
                .enqueueRevert(offchainLookup(batchUrls, query, "0x77"))
                .enqueueRevert(UniversalResolver.HttpError.abi.encodeCall(listOf(bigIntegerOf(404), "not found")))

            resolver(client, gateway.client).resolveAddress("name.eth").send().unwrapError()
                .shouldBeInstanceOf<EnsResolver.Error.CcipCallFailed>().message shouldContain "404"

            val (failures, responses) = batchResponse(client.callbackArgs(1)[0])
            failures shouldBe listOf(true)
            val error = UniversalResolver.HttpError.decodeOrNull((responses as List<*>)[0] as Bytes)
            error?.status shouldBe bigIntegerOf(404)
        }

        test("the contract can continue after a failed request") {
            val gateway = Gateway { HttpStatusCode.NotFound to "0x" }
            val query = batch(Triple(RESOLVER, listOf("https://gateway.example/{sender}/{data}"), Bytes("0x1234")))
            val client = FakeJsonRpcClient()
                .enqueueRevert(offchainLookup(batchUrls, query, "0x77"))
                .enqueue("eth_call", resolved)

            resolver(client, gateway.client).resolveAddress("name.eth").send().unwrap() shouldBe VITALIK
        }

        // regression test: gateway URLs without {sender} were skipped
        test("a gateway URL without parameters gets them in the request body") {
            val gateway = Gateway { HttpStatusCode.OK to "0xaabb" }
            val client = FakeJsonRpcClient()
                .enqueueRevert(offchainLookup(listOf("ftp://unsupported.example", "https://gateway.example/"), Bytes("0x1234"), "0x77"))
                .enqueue("eth_call", resolved)

            resolver(client, gateway.client).resolveAddress("name.eth").send().unwrap() shouldBe VITALIK

            val request = gateway.requests.single()
            request.method shouldBe HttpMethod.Post
            val body = Kotlinx.DEFAULT.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            body.getValue("data").jsonPrimitive.content shouldBe "0x1234"
            body.getValue("sender").jsonPrimitive.content shouldBe UNIVERSAL_RESOLVER.toString()
            client.callbackArgs(1)[0] shouldBe Bytes("0xaabb")
        }

        // regression test: a revert of the callback was not recognized as another lookup
        test("the callback can request another lookup") {
            val gateway = Gateway { HttpStatusCode.OK to "0xaabb" }
            val lookup = offchainLookup(listOf("https://gateway.example/{sender}/{data}"), Bytes("0x1234"), "0x77")
            val client = FakeJsonRpcClient().enqueueRevert(lookup).enqueueRevert(lookup).enqueue("eth_call", resolved)

            resolver(client, gateway.client).resolveAddress("name.eth").send().unwrap() shouldBe VITALIK
            gateway.requests.size shouldBe 2
        }

        test("the number of lookups is limited") {
            val gateway = Gateway { HttpStatusCode.OK to "0xaabb" }
            val lookup = offchainLookup(listOf("https://gateway.example/{sender}/{data}"), Bytes("0x1234"), "0x77")
            val client = FakeJsonRpcClient().enqueueRevert(lookup).enqueueRevert(lookup).enqueueRevert(lookup)

            resolver(client, gateway.client, lookupLimit = 1).resolveAddress("name.eth").send().unwrapError() shouldBe
                EnsResolver.Error.CcipLookupLimit
            gateway.requests.size shouldBe 2
        }

        test("a lookup of another contract is rejected") {
            val client = FakeJsonRpcClient().enqueueRevert(offchainLookup(batchUrls, Bytes("0x1234"), "0x77", sender = RESOLVER))

            resolver(client).resolveAddress("name.eth").send().unwrapError() shouldBe EnsResolver.Error.NestedOffchainLookup
        }

        test("an error of the contract after the lookup is the same as before it") {
            val gateway = Gateway { HttpStatusCode.OK to "0xaabb" }
            val client = FakeJsonRpcClient()
                .enqueueRevert(offchainLookup(listOf("https://gateway.example/{sender}/{data}"), Bytes("0x1234"), "0x77"))
                .enqueueRevert(UniversalResolver.ResolverNotFound.abi.encodeCall(listOf(Bytes("0x00"))))

            resolver(client, gateway.client).resolveAddress("name.eth").send().unwrapError() shouldBe
                EnsResolver.Error.UnknownResolver
        }
    }
})
