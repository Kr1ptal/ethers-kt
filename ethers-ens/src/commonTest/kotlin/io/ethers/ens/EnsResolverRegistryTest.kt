package io.ethers.ens

import io.ethers.core.types.Address
import io.ethers.core.types.CallRequest
import io.ethers.providers.Provider
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe

private val RESOLVER = Address("0x231b0Ee14048e9dCcD1d247744d114a4EB5E8E63")
private val VITALIK = Address("0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045")
private val OFFICIAL_REGISTRY = Address("0x00000000000C2E074eC69A0dFb2997BA6C7d2e1e")
private val CUSTOM_REGISTRY = Address("0x00000000000000000000000000000000000000aa")

private fun FakeJsonRpcClient.recipients() = requests.map { (it.params[0] as CallRequest).to }

/** Covers when names resolve through the ENSv1 registry instead of the Universal Resolver. */
class EnsResolverRegistryTest : FunSpec({
    test("a registry on a chain without the Universal Resolver is read directly") {
        val client = FakeJsonRpcClient().enqueueRegistryAddressResolution(RESOLVER, VITALIK)
        val ens = EnsResolver(Provider(client, 1337L), CUSTOM_REGISTRY)

        ens.resolveAddress("vitalik.eth").send().unwrap() shouldBe VITALIK
        client.recipients() shouldBe listOf(CUSTOM_REGISTRY, RESOLVER, RESOLVER, RESOLVER)
    }

    test("the official registry address on a chain without the Universal Resolver is read directly") {
        val client = FakeJsonRpcClient().enqueueRegistryAddressResolution(RESOLVER, VITALIK)
        val ens = EnsResolver(Provider(client, 1337L), OFFICIAL_REGISTRY)

        ens.resolveAddress("vitalik.eth").send().unwrap() shouldBe VITALIK
        client.recipients() shouldNotContain UNIVERSAL_RESOLVER
    }

    test("a custom registry on mainnet is read directly") {
        val client = FakeJsonRpcClient().enqueueRegistryAddressResolution(RESOLVER, VITALIK)
        val ens = EnsResolver(Provider(client, 1L), CUSTOM_REGISTRY)

        ens.resolveAddress("vitalik.eth").send().unwrap() shouldBe VITALIK
        client.recipients() shouldBe listOf(CUSTOM_REGISTRY, RESOLVER, RESOLVER, RESOLVER)
    }

    test("the official registry passed explicitly uses the Universal Resolver") {
        val client = FakeJsonRpcClient().enqueueAddressResolution(RESOLVER, VITALIK)
        val ens = EnsResolver(Provider(client, 1L), OFFICIAL_REGISTRY)

        ens.resolveAddress("vitalik.eth").send().unwrap() shouldBe VITALIK
        client.recipients() shouldBe listOf(UNIVERSAL_RESOLVER)
    }

    test("Sepolia uses the Universal Resolver") {
        val client = FakeJsonRpcClient().enqueueAddressResolution(RESOLVER, VITALIK)

        EnsResolver(Provider(client, 11155111L)).resolveAddress("vitalik.eth").send().unwrap() shouldBe VITALIK
        client.recipients() shouldBe listOf(UNIVERSAL_RESOLVER)
    }

    test("a Universal Resolver passed explicitly is used on any chain, and with any registry") {
        val universalResolver = Address("0x00000000000000000000000000000000000000bb")
        val client = FakeJsonRpcClient().enqueueAddressResolution(RESOLVER, VITALIK)
        val ens = EnsResolver(Provider(client, 31337L), CUSTOM_REGISTRY, universalResolver)

        ens.resolveAddress("vitalik.eth").send().unwrap() shouldBe VITALIK
        client.recipients() shouldBe listOf(universalResolver)
    }

    test("a Universal Resolver passed explicitly, which is not deployed, falls back to the registry") {
        val client = FakeJsonRpcClient()
            .enqueue("eth_call", "\"0x\"")
            .enqueueRegistryAddressResolution(RESOLVER, VITALIK)
        val ens = EnsResolver(Provider(client, 31337L), CUSTOM_REGISTRY, UNIVERSAL_RESOLVER)

        ens.resolveAddress("vitalik.eth").send().unwrap() shouldBe VITALIK
        client.recipients() shouldBe listOf(UNIVERSAL_RESOLVER, CUSTOM_REGISTRY, RESOLVER, RESOLVER, RESOLVER)
    }

    test("null instead of a Universal Resolver reads the registry directly on mainnet") {
        val client = FakeJsonRpcClient().enqueueRegistryAddressResolution(RESOLVER, VITALIK)
        val ens = EnsResolver(Provider(client, 1L), OFFICIAL_REGISTRY, universalResolverAddress = null)

        ens.resolveAddress("vitalik.eth").send().unwrap() shouldBe VITALIK
        client.recipients() shouldBe listOf(OFFICIAL_REGISTRY, RESOLVER, RESOLVER, RESOLVER)
    }

    test("falls back to the registry on a fork from before the Universal Resolver was deployed") {
        val client = FakeJsonRpcClient()
            .enqueue("eth_call", "\"0x\"")
            .enqueueRegistryAddressResolution(RESOLVER, VITALIK)
        val ens = EnsResolver(Provider(client, 1L))

        ens.resolveAddress("vitalik.eth").send().unwrap() shouldBe VITALIK
        client.recipients() shouldBe listOf(UNIVERSAL_RESOLVER, OFFICIAL_REGISTRY, RESOLVER, RESOLVER, RESOLVER)
    }

    test("the avatar of an address is read from the reverse resolver found in the registry") {
        val client = FakeJsonRpcClient()
            .enqueue("eth_call", "\"${abiWord(RESOLVER)}\"")
            .enqueue("eth_call", "\"${abiString("https://example.com/a.png")}\"")
        val ens = EnsResolver(Provider(client, 1337L), CUSTOM_REGISTRY)

        ens.resolveAvatar(VITALIK).send().unwrap() shouldBe "https://example.com/a.png"
        client.recipients() shouldBe listOf(CUSTOM_REGISTRY, RESOLVER)
    }
})
