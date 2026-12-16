# ethers-rpc

Chain-agnostic JSON-RPC 2.0 transport over HTTP and WebSocket: clients, request objects, batching, subscriptions and
the error type. Targets JVM, Android, macOS and iOS. Its code is in package `io.ethers.providers` (and
`io.ethers.providers.types`), so its imports look like they come from ethers-providers. Most users get it transitively:
[ethers-providers](../ethers-providers/README.md) (EVM) and [ethers-solana](../ethers-solana/README.md) (Solana) both
build on it and expose it through an `api` dependency. Depend on it directly only to talk JSON-RPC to some other service
without the EVM types.

## Features

- **JSON-RPC client interface**: `JsonRpcClient` with `request(method, params, resultDeserializer)`,
  `requestBatch(batch)` and `subscribe(params, resultDeserializer)`; results decode straight from the response with any
  kotlinx `DeserializationStrategy`. Implement it to wrap or replace the transport, e.g. for caching or routing.
- **HTTP transport**: `HttpClient` sends single and batch requests over ktor (CIO engine on JVM/Android, Darwin on
  Apple). Subscriptions are not supported and fail with an `RpcError`.
- **WebSocket transport**: `WsClient` supports single, batch and subscription requests. It reconnects automatically
  on a dropped connection, resubmits requests that were not answered, and resubscribes active subscriptions (or closes
  them when `resubscribeOnReconnect` is false). A stream is closed, never silently skipped ahead, if an event can't be
  decoded or the server rejects a resubscribe. Connect and read timeouts are configurable.
- **Client configuration**: `RpcClientConfig` sets the ktor `client`, `requestHeaders` (e.g. auth),
  `resubscribeOnReconnect`, `connectTimeoutMs`, `readTimeoutMs` and `subscriptionDescriptor`. Both clients take it in
  their constructor.
- **Subscription protocols**: `SubscriptionDescriptor` maps a stream to its subscribe, unsubscribe and notification
  methods, and can mark terminal events; `SubscriptionDescriptor.ETHEREUM` (`eth_subscribe`) is the default.
  ethers-solana supplies its own.
- **Requests**: `RpcRequest` is a lazy request, sent with `send()` (suspending), `sendAwait()` (blocking) or
  `sendAsync()` (`CompletableFuture`); the last two exist on JVM/Android only. Compose with `map`, `mapError`,
  `andThen`, `orElse`, `onSuccess`, `onFailure`. Implementations: `RpcCall` (one JSON-RPC method) and
  `SuppliedRpcRequest` (a result from any suspending function).
- **Batching**: `batchRequest(r1, ..., r12)` sends up to 12 typed requests as one batch (`awaitSuspend()`, or `await()`
  on JVM/Android, then `unwrap()`); `List<RpcRequest>.send()` / `sendAwait()` / `sendAsync()` batches a list into a
  `BatchResponse`; `BatchRpcRequest` with `request.batch(batch)` builds one by hand, returning a `BatchRpcResponse` per
  request. A client that wraps another forwards a batch with `BatchRpcRequest.sendWith`.
- **Subscriptions**: `RpcSubscribe` (implemented by `RpcSubscribeCall`) resolves to a `ChannelReceiver` of decoded
  events, with the same terminals and combinators as `RpcRequest`.
- **Parameters**: `RpcParams`, built with `rpcParams(a, b, ...)`, `buildRpcParams { add(...) }` or
  `RpcParams.ofJson(...)`, serialized lazily when the request is written.
- **Errors**: requests never throw; they return a `Result` whose error is an `RpcError` with the JSON-RPC `code`,
  `message` and `data`, named checks (`isMethodNotFound`, `isExecutionError`, `isCallTimeout`, ...) and `CODE_*`
  constants for the standard and client-side codes. `Result` and `ThrowableError` are in ethers-common
  (`io.ethers.core`).
- **Decoding helpers**: `DeserializationStrategy.map` derives a strategy from an existing one; `HexByteArraySerializer`
  decodes 0x-hex strings into `ByteArray`.

## 💻 Example

```kotlin
// any JSON-RPC 2.0 endpoint; WsClient for subscriptions
val config = RpcClientConfig().requestHeaders(mapOf("Authorization" to "Bearer <token>"))
val client = WsClient("<ws-url>", config)

// a request for any method, decoded with any kotlinx DeserializationStrategy
val chainId = RpcCall(client, "eth_chainId", RpcParams.EMPTY, String.serializer())
val params = rpcParams("0x0000000000000000000000000000000000000000", "latest")
val balance = RpcCall(client, "eth_getBalance", params, String.serializer())

// send it on its own...
println(chainId.send().unwrap())

// ...or send several in one JSON-RPC batch
val results = listOf(chainId, balance).send().unwrap()

// errors are returned, not thrown
RpcCall(client, "no_such_method", RpcParams.EMPTY, String.serializer()).send().onFailure { err ->
    if (err.isMethodNotFound) println(err.message)
}

// a subscription delivers decoded events through a ChannelReceiver
val heads = client.subscribe(rpcParams("newHeads"), JsonObject.serializer()).unwrap()
heads.forEachSuspend { println(it) }
```

## More

- Tests: [src/commonTest](src/commonTest/kotlin/io/ethers/providers) (HTTP and WebSocket clients, batch forwarding,
  `RpcError`), [RpcCombinatorTest.kt](src/commonTest/kotlin/io/ethers/providers/types/RpcCombinatorTest.kt)
  (`map`/`andThen`/`orElse`), [RpcParamsTest.kt](src/commonTest/kotlin/io/ethers/providers/types/RpcParamsTest.kt).
- [BatchRequests.kt](../examples/src/jvmSharedMain/kotlin/io/ethers/examples/batchrequests/BatchRequests.kt): typed
  `batchRequest` and a hand-built `BatchRpcRequest`.
- [ethers-providers](../ethers-providers/README.md): the EVM API (`Provider`, `Middleware`) on top of this transport,
  and a longer explanation of requests, results and terminals.
- [ethers-solana](../ethers-solana/README.md): the Solana API on top of this transport.
