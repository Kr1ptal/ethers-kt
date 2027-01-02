package io.ethers.ens

import io.ethers.core.isFailure
import io.ethers.core.types.Address
import io.ethers.providers.Provider
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

// NOTE: this suite makes live calls against a public mainnet endpoint, so it lives in jvmSharedTest rather than
// commonTest - it is an integration test, not a unit test, and should not run on every target.
private const val MAINNET_HTTP_RPC = "https://ethereum-rpc.publicnode.com"

class EnsResolverIntegrationTest : FunSpec({
    data class EnsNameTestData(
        val ensName: String = "",
        val nameHash: String = "",
        val resolverAddr: Address = Address.ZERO,
        val resolvedAddr: Address = Address.ZERO,
        val key: String = "",
        val resolvedRecord: String = "",
        val resolvedUri: String? = null,
    )

    context("Init provider and resolver") {
        val ensResolver = Provider.builder(MAINNET_HTTP_RPC).build().map(::EnsResolver).unwrap()

        // Names of integration-tests.eth and the other names marked "ENS test case" are maintained by ENS for tests of
        // libraries: https://github.com/ensdomains/resolution-tests/blob/main/test-cases.json
        context("ENSv2 readiness") {
            // https://docs.ens.domains/web/ensv2-readiness - 0x1111... if not resolved through the Universal Resolver
            test("Address") {
                ensResolver.resolveAddress("ur.integration-tests.eth").send().unwrap() shouldBe
                    Address("0x2222222222222222222222222222222222222222")
            }

            test("Reverse resolution") {
                ensResolver.resolveEnsName(Address("0x3AF5CFc7C7f29Da9d7758339b8eaB6a78550Cbed")).send().unwrap() shouldBe
                    "ur-reverse.integration-tests.eth"
            }
        }

        context("To address") {
            context("Valid ENS names - No wildcard") {
                withData(
                    listOf(
                        EnsNameTestData(
                            ensName = "resolver.eth",
                            nameHash = "0x469fbad6482d86a40a35d188cb7f8256302a5d6c50e9071c4f4e9f7604b2cac8",
                            resolvedAddr = Address("0x231b0Ee14048e9dCcD1d247744d114a4EB5E8E63"),
                        ),
                        EnsNameTestData(
                            ensName = "rEsoLvEr.ETh",
                            nameHash = "0x469fbad6482d86a40a35d188cb7f8256302a5d6c50e9071c4f4e9f7604b2cac8",
                            resolvedAddr = Address("0x231b0Ee14048e9dCcD1d247744d114a4EB5E8E63"),
                        ),
                        // ENS test case, migrated to ENSv2. The other names here are not migrated.
                        EnsNameTestData(
                            ensName = "integration-tests.eth",
                            nameHash = "0xfcd5690f4fbdba216fb9c72549465dcc97b176487a5bf77de88a6da8c866827a",
                            resolvedAddr = Address("0xeE9eeaAB0Bb7D9B969D701f6f8212609EDeA252E"),
                        ),
                    ),
                ) {
                    ensResolver.resolveAddress(it.ensName).send().unwrap() shouldBe it.resolvedAddr
                }
            }

            context("Valid ENS names - Wildcard") {
                withData(
                    listOf(
                        // ENS test case
                        EnsNameTestData(
                            ensName = "moo331.nft-owner.eth",
                            resolvedAddr = Address("0x51050ec063d393217B436747617aD1C2285Aeeee"),
                        ),
                    ),
                ) {
                    ensResolver.resolveAddress(it.ensName).send().unwrap() shouldBe it.resolvedAddr
                }
            }

            context("Valid ENS names - Offchain") {
                withData(
                    listOf(
                        // ENS test case
                        EnsNameTestData(
                            ensName = "test.offchaindemo.eth",
                            resolvedAddr = Address("0x779981590E7Ccc0CFAe8040Ce7151324747cDb97"),
                        ),
                        // ENS test case, a DNS name
                        EnsNameTestData(
                            ensName = "pokersback.com",
                            resolvedAddr = Address("0x534631Bcf33BDb069fB20A93d2fdb9e4D4dD42CF"),
                        ),
                        EnsNameTestData(
                            ensName = "1.offchainexample.eth",
                            resolvedAddr = Address("0x41563129cDbbD0c5D3e1c86cf9563926b243834d"),
                        ),
                    ),
                ) {
                    ensResolver.resolveAddress(it.ensName).send().unwrap() shouldBe it.resolvedAddr
                }
            }
        }

        context("To text") {
            context("Valid ENS names - No wildcard") {
                withData(
                    listOf(
                        EnsNameTestData(
                            ensName = "luc.eth",
                            key = "email",
                            resolvedRecord = "luc@ens.domains",
                        ),
                        // ENS test case, migrated to ENSv2
                        EnsNameTestData(
                            ensName = "integration-tests.eth",
                            key = "avatar",
                            resolvedRecord = "https://raw.githubusercontent.com/ensdomains/resolution-tests/refs/heads/main/assets/avatar.svg",
                        ),
                    ),
                ) {
                    ensResolver.resolveText(it.ensName, it.key).send().unwrap() shouldBe it.resolvedRecord
                }
            }

            context("Valid ENS names - Offchain") {
                withData(
                    listOf(
                        EnsNameTestData(
                            ensName = "1.offchainexample.eth",
                            key = "email",
                            resolvedRecord = "nick@ens.domains",
                        ),
                        // ENS test case
                        EnsNameTestData(
                            ensName = "test.offchaindemo.eth",
                            key = "description",
                            resolvedRecord = "asdflkjasdflkjasdf",
                        ),
                    ),
                ) {
                    ensResolver.resolveText(it.ensName, it.key).send().unwrap() shouldBe it.resolvedRecord
                }
            }
        }

        context("Reverse resolution") {
            context("Valid - No wildcard") {
                withData(
                    listOf(
                        EnsNameTestData(
                            ensName = "registrar.firefly.eth",
                            resolvedAddr = Address("0x6fC21092DA55B392b045eD78F4732bff3C580e2c"),
                        ),
                        // ENS test case
                        EnsNameTestData(
                            ensName = "devrel.enslabs.eth",
                            resolvedAddr = Address("0xeE9eeaAB0Bb7D9B969D701f6f8212609EDeA252E"),
                        ),
                    ),
                ) {
                    ensResolver.resolveEnsName(it.resolvedAddr).send().unwrap() shouldBe it.ensName
                }
            }
        }

        context("Avatars") {
            context("Valid avatar - ENS to Avatar") {
                withData(
                    listOf(
                        // ENS test case, migrated to ENSv2
                        EnsNameTestData(
                            ensName = "integration-tests.eth",
                            resolvedUri = "https://raw.githubusercontent.com/ensdomains/resolution-tests/refs/heads/main/assets/avatar.svg",
                        ),
                        // HTTPS
                        EnsNameTestData(
                            ensName = "parishilton.eth",
                            resolvedUri = "https://i.imgur.com/YW3Hzph.jpg",
                        ),
                        // IPFS
                        EnsNameTestData(
                            ensName = "cdixon.eth",
                            resolvedUri = "https://ipfs.io/ipfs/QmYA6ZpEARgHvRHZQdFPynMMX8NtdL2JCadvyuyG2oA88u",
                        ),
                        // TODO uncomment
                        // ERC-1155 with IPFS link
//                        EnsNameTestData(
//                            ensName = "vitalik.eth",
//                            resolvedUri = "https://ipfs.io/ipfs/QmSP4nq9fnN9dAiCj42ug9Wa79rqmQerZXZch82VqpiH7U/image.gif",
//                        ),
                        // Data
                        EnsNameTestData(
                            ensName = "0age.eth",
                            resolvedUri = "data:image/svg+xml;base64,PD94bWwgdmVyc2lvbj0iMS4wIiBlbmNvZGluZz0iVVRGLTgiPz48c3ZnIHN0eWxlPSJiYWNrZ3JvdW5kLWNvbG9yOmJsYWNrIiB2aWV3Qm94PSIwIDAgNTAwIDUwMCIgeG1sbnM9Imh0dHA6Ly93d3cudzMub3JnLzIwMDAvc3ZnIj48cmVjdCB4PSIxNTUiIHk9IjYwIiB3aWR0aD0iMTkwIiBoZWlnaHQ9IjM5MCIgZmlsbD0iIzY5ZmYzNyIvPjwvc3ZnPg==",
                        ),
                    ),
                ) {
                    ensResolver.resolveAvatar(it.ensName).send().unwrap() shouldBe it.resolvedUri
                }
            }
            // TODO uncomment
//            context("Valid avatar - Address to avatar") {
//                withData(
//                    listOf(
//                        // ERC-721 - with IPFS link
//                        EnsNameTestData(
//                            resolvedAddr = Address("0x9Df11Fd2971eBD0d342d5f3E250A18bb7E6CFA3d"),
//                            resolvedUri = "https://ipfs.io/ipfs/QmaBHu7XS3Pk6hr5bXF52AuBSexX9X6LfeMgyfjKi3X8Xn/83b6379343d91f4d5178e8ba7cac1120",
//                        ),
//                    ),
//                ) {
//                    ensResolver.resolveAvatar(it.resolvedAddr).send().resultOrThrow() shouldBe it.resolvedUri
//                }
//            }
        }

        context("Testing errors") {
            val key = "email"

            // Testing [EnsResolver.Error.EnsNameInvalid]
            test("Invalid ENS names") {
                listOf("", "\t", ".", "\n.").forEach {
                    val resolveAddr = ensResolver.resolveAddress(it).send()
                    resolveAddr.isFailure() shouldBe true
                    resolveAddr.unwrapError().shouldBeInstanceOf<EnsResolver.Error.EnsNameInvalid>()

                    val resolveText = ensResolver.resolveText(it, key).send()
                    resolveText.isFailure() shouldBe true
                    resolveText.unwrapError().shouldBeInstanceOf<EnsResolver.Error.EnsNameInvalid>()
                }
            }

            // Testing [EnsResolver.Error.Normalisation]
            test("Failed normalisation") {
                val resolveAddr = ensResolver.resolveAddress("xn--u-ccb.com").send()
                resolveAddr.isFailure() shouldBe true
                resolveAddr.unwrapError().shouldBeInstanceOf<EnsResolver.Error.Normalisation>()

                val resolveText = ensResolver.resolveAddress("xn--u-ccb.com").send()
                resolveText.isFailure() shouldBe true
                resolveText.unwrapError().shouldBeInstanceOf<EnsResolver.Error.Normalisation>()
            }

            // Testing [EnsResolver.Error.UnknownResolver]
            context("Resolver not found") {
                withData(
                    listOf(
                        EnsNameTestData(
                            ensName = "123.kriptalABC.ethereum",
                        ),
                        // only ENS can register a name below its test name
                        EnsNameTestData(
                            ensName = "does-not-exist.integration-tests.eth",
                        ),
                    ),
                ) {
                    val resolveAddr = ensResolver.resolveAddress(it.ensName).send()
                    resolveAddr.isFailure() shouldBe true
                    resolveAddr.unwrapError().shouldBeInstanceOf<EnsResolver.Error.UnknownResolver>()

                    val resolveText = ensResolver.resolveText(it.ensName, key).send()
                    resolveText.isFailure() shouldBe true
                    resolveText.unwrapError().shouldBeInstanceOf<EnsResolver.Error.UnknownResolver>()

                    val resolveEns = ensResolver.resolveEnsName(Address.ZERO).send()
                    resolveEns.isFailure() shouldBe true
                    resolveEns.unwrapError().shouldBeInstanceOf<EnsResolver.Error.EnsNameInvalid>()
                }
            }

            // Testing [EnsResolver.Error.UnsupportedSelector]
            test("Unsupported selector") {
                // the resolver of addr.reverse only resolves names of addresses
                val resolveText = ensResolver.resolveText("addr.reverse", key).send()
                resolveText.isFailure() shouldBe true
                val error = resolveText.unwrapError()
                error.shouldBeInstanceOf<EnsResolver.Error.UnsupportedSelector>()
                error.selector shouldBe "0x59d1d43c"
            }

            // Testing [EnsResolver.Error.IncorrectOwner]
            context("Incorrect owner") {
                /*context("Avatars - is not NFT owner") {
                    withData(
                        listOf(
                            // ERC-721 with IPFS link
                            EnsNameTestData(
                                ensName = "ikehaya-nft.eth",
                                resolvedUri = "https://ipfs.io/ipfs/QmdKkwCE8uVhgYd7tWBfhtHdQZDnbNukWJ8bvQmR6nZKsk",
                            ),
                        ),
                    ) {
                        val resolveAvatar = ensResolver.resolveAvatar(it.ensName).send()
                        resolveAvatar.isFailure() shouldBe true
                        resolveAvatar.unwrapError().shouldBeInstanceOf<EnsResolver.Error.IncorrectOwner>()
                    }
                }*/

                // TODO: when mocking
                context("Reverse resolve - Incorrect owner")
            }

            // Testing unknown ENS name - zero address, empty record (resolveAddress, resolveText)
            context("Resolve to NULL") {
                withData(
                    listOf(
                        EnsNameTestData(
                            ensName = "123.resolver.eth",
                            nameHash = "0x64bf75ddd015a28cd5d190af0881c31c40337b59221ee4812e94833bd78993cd",
                            resolverAddr = Address("0x231b0Ee14048e9dCcD1d247744d114a4EB5E8E63"), // PublicResolver
                        ),
                    ),
                ) {
                    val resolveAddress = ensResolver.resolveAddress(it.ensName).send()
                    resolveAddress.isFailure() shouldBe true
                    val error = resolveAddress.unwrapError()
                    error.shouldBeInstanceOf<EnsResolver.Error.UnknownEnsName>()
                    error.resolverAddr shouldBe it.resolverAddr
                    error.nameHash shouldBe it.nameHash

                    ensResolver.resolveText(it.ensName, "").send().unwrap() shouldBe ""
                }
            }

            // Testing [EnsResolver.Error.UnsupportedScheme]
            // TODO: when mocking
            context("Avatars - UnsupportedScheme")

            // Testing [EnsResolver.Error.AvatarParsing]
            // TODO: when mocking
            context("Avatars - AvatarParsing")
        }
    }
})
