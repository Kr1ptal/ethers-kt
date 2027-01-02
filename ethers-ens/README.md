# ethers-ens

Support for [ENS](https://docs.ens.domains/) name resolution, reverse resolution, text records and avatars, including
[wildcard resolution (ENSIP-10)](https://docs.ens.domains/ens-improvement-proposals/ensip-10-wildcard-resolution)
and [CCIP-Read offchain resolution (ERC-3668)](https://eips.ethereum.org/EIPS/eip-3668). Package `io.ethers.ens`.
Pure common code, so it runs on every target the library supports. Add it as its own dependency; it builds on
ethers-providers and ethers-abi, which it brings in transitively.

## Features

- **ENSv1 and ENSv2 names**: on Ethereum mainnet and Sepolia, every lookup goes through the
  [Universal Resolver](https://docs.ens.domains/resolvers/universal), so names resolve whether or not they are
  [migrated to ENSv2](https://docs.ens.domains/ensv2/migration).
- **Forward resolution**: `EnsResolver.resolveAddress(name)`, with wildcard resolution and CCIP-Read offchain lookups
  (nested lookups are limited by the `ccipLookupLimit` constructor argument, default 4). Batched lookups
  ([ENSIP-21](https://docs.ens.domains/ensip/21)) are executed locally, so requests go straight to the gateways of the
  name.
- **Reverse resolution**: `EnsResolver.resolveEnsName(address)`, verified by resolving the name forward again.
- **Text records**: `EnsResolver.resolveText(name, key)`.
- **Avatars** (ENSIP-12): `EnsResolver.resolveAvatar(name)` / `resolveAvatar(address)` return a URL; `https` and `data`
  URIs are returned as-is, `ipfs` URIs are rewritten to a gateway, and ERC-721 / ERC-1155 NFT avatars are checked for
  ownership and resolved through the token's metadata.
- **ENS-name account reads**: `EnsResolver.getBalance`, `getCode`, `getTransactionCount` and `getStorage` take a name in
  place of an `Address`.
- **ENS names in call requests**: `EnsMiddleware` is a `Middleware` layer that accepts an `EnsCallRequest` in `call`,
  `estimateGas`, `createAccessList`, `fillTransaction`, `traceCall`, `callMany` and `traceCallMany`. Build the request
  with `EnsCallRequest(name) { ... }`, `CallRequest.toEns(name)`, or `ensRequest.copy { ... }`.
- **Resolution cache**: `EnsNameCache` (default `TtlEnsNameCache`, 5 minute ttl via `EnsNameCache(ttl = ...)`), or your
  own thread-safe implementation passed to `EnsResolver`.
- **Typed errors**: every `EnsResolver` request fails with an `EnsResolver.Error` subclass (e.g. `UnknownEnsName`,
  `UnknownResolver`, `CcipCallFailed`, `AvatarParsing`). `EnsMiddleware` wraps it in an `RpcError` with code
  `EnsMiddleware.CODE_ENS_RESOLUTION_FAILED`.
- **Name normalization and hashing**: `EnsNormalize.normalize(name)` (ENSIP-15, package `io.ethers.ens.normalize`,
  throwing `InvalidLabelException` on an invalid name), `NameHash.nameHash(name)` and
  `NameHash.dnsEncode(name)`.
- **Contract bindings**: generated wrappers `UniversalResolver`, `EnsRegistry`, `ExtendedResolver` (incl. the
  `OffchainLookup` error), `ERC721` and `ERC1155`, usable directly.
- **Networks**: Ethereum mainnet, Sepolia, Goerli, Rinkeby and Ropsten are built in, picked by the provider's chain id.
  On other chains pass the address of an ENSv1 registry as `registryAddress` to the `EnsResolver` constructor.

## How names are resolved

| Chain and registry                              | Resolved through                           |
|-------------------------------------------------|--------------------------------------------|
| Mainnet or Sepolia, with the official registry  | Universal Resolver (ENSv1 and ENSv2 names) |
| Any other chain, or a custom `registryAddress`  | The ENSv1 registry at that address         |
| Any chain, with `universalResolverAddress` passed | The Universal Resolver at that address     |

Pass `universalResolverAddress` on a mainnet fork with another chain id, or for your own ENS deployment:

```kotlin
val ens = EnsResolver(
    provider,
    registryAddress = Address("0x00000000000C2E074eC69A0dFb2997BA6C7d2e1e"),
    universalResolverAddress = Address("0xeEeEEEeE14D718C2B47D9923Deab1335E144EeEe"),
)
```

If there is no contract at the address of the Universal Resolver, e.g. on a fork of a block from before it was deployed,
the registry is used instead. Pass `null` to always use the registry.

The Universal Resolver needs one node call for an address or a text record, two for an offchain record, and two for a
reverse lookup.

These failures describe a name without the requested record:

- `UnknownResolver`: neither the name nor a parent with wildcard support has a resolver, e.g. because the name is not
  registered.
- `UnknownEnsName`: the name has a resolver, but no address. `resolveAddress` never returns the zero address through the
  Universal Resolver. A missing text record is an empty string.
- `UnsupportedSelector`: the resolver does not support this kind of record.

## Two entry points

The module has two entry points. Errors are values, as everywhere in the library: sending a request returns a
`Result`, and `unwrap()` throws on failure.

**`EnsResolver`: explicit resolution.** Use it when you want to resolve something and care about *why* it failed,
since errors are typed as `EnsResolver.Error`. Its ENS-name overloads cover the account-scoped RPC methods, which take
a bare `Address` and so cannot be intercepted by a middleware.

**`EnsMiddleware`: ENS names in call requests.** Use it to pass a name anywhere a call request is accepted. It is a
real `Middleware` layer, so it composes with other layers and can be used as a drop-in provider. `EnsCallRequest` is
immutable, like `CallRequest`. The recipient is always the ENS name: any `to` set on the wrapped request is replaced by
the resolved address. Use a plain `CallRequest` to target a raw address. Requests that are not an `EnsCallRequest` pass
through untouched.

Things to know about `EnsMiddleware`:

- `Middleware` fixes the error type to `RpcError`, so an ENS failure arrives as an `RpcError` with code
  `EnsMiddleware.CODE_ENS_RESOLUTION_FAILED` and the typed `EnsResolver.Error` as its `cause`. Reach for
  `EnsResolver` directly when you need the typed error.
- In the batch methods (`callMany`, `traceCallMany`) every name resolves concurrently: a batch exists to save round
  trips, and resolving names one after another in front of it would cost more than it saves. A name that cannot be
  resolved fails the **whole batch** rather than becoming one failed entry: per-entry failures are reported as
  `CallFailedError`, which carries only a string, and an unresolvable name is bad input rather than an execution
  result.
- Passing an `EnsCallRequest` to a provider that is not wrapped in `EnsMiddleware` throws an `IllegalStateException`
  naming the fix, rather than silently sending a call with no recipient.

## 💻 Example

The snippet uses the blocking `buildAwait`/`sendAwait` terminals, which exist only on JVM and Android. From common code,
or from any coroutine, call the suspending `build()`/`send()` instead; everything else is identical.

```kotlin
val provider = Provider.builder("<URL>").buildAwait().unwrap()
val ens = EnsResolver(provider)

val address = ens.resolveAddress("vitalik.eth").sendAwait().unwrap()
val twitter = ens.resolveText("vitalik.eth", "com.twitter").sendAwait().unwrap()
val name = ens.resolveEnsName(address).sendAwait().unwrap()
val avatar = ens.resolveAvatar("vitalik.eth").sendAwait().unwrap()
val balance = ens.getBalance("vitalik.eth", BlockId.LATEST).sendAwait().unwrap()

// or: ENS names wherever a call request is accepted
val ensProvider = EnsMiddleware(provider, ens)
val result = ensProvider
    .call(EnsCallRequest("vitalik.eth") { data = callData }, BlockId.LATEST)
    .sendAwait()
    .unwrap()
```

## More

- [EnsResolverIntegrationTest.kt](src/jvmSharedTest/kotlin/io/ethers/ens/EnsResolverIntegrationTest.kt): resolution,
  text records, avatars and offchain names against mainnet.
- [EnsResolverUniversalResolverTest.kt](src/commonTest/kotlin/io/ethers/ens/EnsResolverUniversalResolverTest.kt),
  [EnsResolverRegistryTest.kt](src/commonTest/kotlin/io/ethers/ens/EnsResolverRegistryTest.kt): what is sent to the
  Universal Resolver, its errors, batched offchain lookups, and when the registry is used instead.
- [EnsMiddlewareTest.kt](src/commonTest/kotlin/io/ethers/ens/EnsMiddlewareTest.kt),
  [EnsMiddlewareBatchTest.kt](src/commonTest/kotlin/io/ethers/ens/EnsMiddlewareBatchTest.kt): `EnsMiddleware`, incl.
  `callMany` / `traceCallMany`.
- [EnsCallRequestTest.kt](src/commonTest/kotlin/io/ethers/ens/EnsCallRequestTest.kt): building `EnsCallRequest`
  (builder lambda, `toEns`, `copy`).
- [EnsResolverAccountTest.kt](src/commonTest/kotlin/io/ethers/ens/EnsResolverAccountTest.kt): `getBalance` and the other
  ENS-name account reads; [EnsNameCacheTest.kt](src/commonTest/kotlin/io/ethers/ens/EnsNameCacheTest.kt): the cache.
- Related: [ethers-providers](../ethers-providers/README.md) (`Provider`, `Middleware`),
  [ethers-abi](../ethers-abi/README.md) (contract calls).
