# ethers-providers

The EVM JSON-RPC API: `Provider` and the `Middleware` interfaces covering the `eth_`, `debug_`, `net_`, `txpool_` and
`web3_` namespaces, plus filter polling, subscriptions and pending transactions. Package `io.ethers.providers`. Targets
JVM, Android, macOS and iOS; `AnvilProvider` is JVM-only. Depend on it directly for RPC access; `ethers-ens` and
contract bindings from `ethers-abigen` pull it in transitively.

The transport layer (`JsonRpcClient`, `HttpClient`, `WsClient`, `RpcRequest`, `BatchRpcRequest`, `batchRequest`,
`RpcSubscribe`, `RpcError`) lives in [ethers-rpc](../ethers-rpc/README.md), in the same `io.ethers.providers` package.
This module exposes it through an `api` dependency, so there is nothing extra to add.

## Features

### Connecting

- **Provider construction**: `Provider.builder(url)` returns a `ProviderBuilder`; `http`/`https` URLs get an
  `HttpClient` transport, `ws`/`wss` a `WsClient`. `build()` resolves the chain id via `eth_chainId`, `build(chainId)`
  makes no RPC call, and `buildAwait()` blocks (JVM/Android). Options: `headers`, `httpClient` (custom ktor client),
  `connectTimeout`, `readTimeout`, `resubscribeOnReconnect`, or a full `RpcClientConfig` via `config`. Failures are
  `Provider.Error` (`Provider.UnsupportedUrlProtocol`, `Provider.UnableToGetChainId`). `Provider(client, chainId)`
  wraps any `JsonRpcClient` directly.
- **Middleware**: `Middleware` (package `io.ethers.providers.middleware`) combines `EthApi`, `DebugApi`, `NetApi`,
  `TxpoolApi` and `Web3Api`. `Provider` is the bottom-most layer; write your own by delegating to `inner`
  (`class MyMiddleware(override val inner: Middleware) : Middleware by inner`) and overriding what you need.
  `EnsMiddleware` in [ethers-ens](../ethers-ens/README.md) is one such layer.

### `eth_` namespace (`EthApi`)

- **Chain and state reads**: `getBlockNumber`, `getBalance`, `getCode`, `getStorage`, `getTransactionCount`,
  `isNodeSyncing`. Every block-scoped method has `Hash`, `Long` and `BlockId` overloads.
- **Blocks, transactions and receipts**: `getBlockHeader`, `getBlockWithHashes`, `getBlockWithTransactions`,
  `getUncleBlockHeader`, `getUncleBlocksCount`, `getBlockTransactionCount`, `getTransactionByHash`,
  `getTransactionByBlockAndIndex`, `getRawTransactionByBlockAndIndex`, `getTransactionReceipt`, `getBlockReceipts`.
- **Calls with state and block overrides**: `call(call, blockId, stateOverride, blockOverride)` and overloads, taking
  any `IntoCallRequest` (a `CallRequest` or a contract call) plus optional `StateOverride` / `BlockOverride` from
  ethers-core.
- **callMany bundles** (`eth_callMany`): `callMany(blockId, calls, transactionIndex, stateOverride, blockOverride)`
  runs calls one after another on top of the state left by the previous ones, starting at any transaction index;
  `callMany(blockId, bundles: List<CallBundle>, ...)` runs several bundles, each with its own `BlockOverride`. Each
  call's outcome is a `Result<Bytes, CallFailedError>`.
- **Gas, fees and access lists**: `estimateGas`, `createAccessList`, `getGasPrice`, `getMaxPriorityFeePerGas`,
  `getBlobBaseFee`, `getFeeHistory` (with optional reward percentiles).
- **Sending transactions**: `fillTransaction` fills nonce, gas limit and fees of a `CallRequest` into a
  `TransactionUnsigned` (via `eth_fillTransaction`, falling back to filling it locally when the node lacks the
  method). `sendRawTransaction` takes a `TransactionSigned`, `Bytes` or `ByteArray` and returns a `PendingTransaction`,
  whose `inclusion(retries, interval, confirmations)` waits for the receipt (`awaitInclusion` / `inclusionAsync` on
  JVM/Android) and fails with `PendingInclusion.Error`. Signing is `Signer.signTransaction` in
  [ethers-signers](../ethers-signers/README.md).
- **Logs**: `getLogs(filter: LogFilter)`, or all logs of one block via `getLogs(blockId)`.
- **Filter polling**: `watchLogs`, `watchNewBlockHashes`, `watchNewPendingTransactionHashes`,
  `watchNewPendingTransactions` install a server-side filter and return a `FilterPoller`, which polls
  `eth_getFilterChanges` (default every 7 s, change with `withInterval`). Works over any transport.
- **Subscriptions**: `subscribeLogs`, `subscribeNewHeads`, `subscribeNewPendingTransactions`,
  `subscribeNewPendingTransactionHashes` return an `RpcSubscribe`, sent as `eth_subscribe`. WebSocket only.

### Other namespaces

- **Tracing** (`DebugApi`): `traceCall`, `traceCallMany`, `traceTransaction` and `traceBlock`, each taking a
  `TracerConfig`. The tracers (`CallTracer`, `PrestateTracer`, `FourByteTracer`, `MuxTracer`, `StructTracer`,
  `JSTracer`, `NoopTracer`) are in ethers-core, package `io.ethers.core.types.tracers`.
- **Raw debug getters** (`DebugApi`): `getRawBlockHeader`, `getRawBlockWithTransactions`, `getRawReceipts`,
  `getRawTransaction`, `printBlock`.
- **Txpool** (`TxpoolApi`): `txpoolContent`, `txpoolContentFrom`, `txpoolStatus`, `txpoolInspect`.
- **Net and web3** (`NetApi`, `Web3Api`): `isListening`, `getPeerCount`, `getVersion`, `getClientVersion`.

### Testing

- **Anvil** (JVM only, `src/jvmMain`): `AnvilBuilder` spawns a local [Anvil](https://book.getfoundry.sh/reference/anvil/)
  node (port, chain id, block time, mnemonic, fork URL / block / transaction, extra args) as an `AnvilInstance` with
  funded `accounts`. `AnvilProvider.fromAnvil(instance)` wraps it in a `Middleware` with Anvil's cheat codes:
  `setBalance`, `setCode`, `setNonce`, `setStorageAt`, `setAutoImpersonate`, `mineNextBlock`, `setAutoMine`,
  `setNextBlockTimestamp`, `elapseBlockTime`, `getSnapshot` / `revertSnapshot`, `forkState`, `dumpBlockchainState`,
  and more. Package `io.ethers.providers.bindings` holds `AnvilBuilder` and `AnvilInstance`.

Elsewhere: contract calls and event filters (`ReadFunctionCall`, `EventFilter.watch` / `subscribe`) and `Multicall3`
are in [ethers-abi](../ethers-abi/README.md); request and response types (`CallRequest`, `LogFilter`, `BlockId`,
`StateOverride`, `TransactionReceipt`, ...) are in [ethers-core](../ethers-core/README.md).

## Requests, results and terminals

Each `Provider` function returns an `RpcRequest` without sending it. Send it on its own with `send()`, or add it to a
batch: `batchRequest(r1, r2, ...)` for up to 12 typed requests, `List<RpcRequest>.send()` for a homogeneous list, or
`request.batch(BatchRpcRequest())` to build one by hand.

All requests are **asynchronous** and coroutine-based: `send()` suspends rather than blocking the calling thread. On JVM
and Android every terminal also has a blocking (`Await` suffix, e.g. `sendAwait`, `buildAwait`, `awaitInclusion`) and a
`CompletableFuture` (`Async` suffix, e.g. `sendAsync`, `inclusionAsync`) variant, so Java callers need no wrapping.
Those variants are inherited members that exist only on those two platforms; from common code, use the suspending form.

A sent request returns a `Result`, holding either the value or the error. RPC requests never throw: errors implement
`ThrowableError`, and the transport's `RpcError` exposes the JSON-RPC error code with named checks (`isMethodNotFound`,
`isExecutionError`, ...). `unwrap()` returns the value or throws; `unwrapOrNull()`, `unwrapElse(default)`,
`unwrapOrReturn { }`, `onFailure { }` and `toException()` cover the other cases.

## Subscriptions and polling

`eth_subscribe` needs a transport that can push. `WsClient` supports it; `HttpClient` fails every subscription call with
an `RpcError` (code `CODE_METHOD_NOT_FOUND`) rather than throwing. WebSocket clients reconnect automatically on a
dropped connection and, unless `resubscribeOnReconnect(false)` is set on the builder, resubscribe all active
subscriptions.

A stream that can't go on is closed, after logging the error: when an event can't be decoded, the node rejects a
resubscribe, or a polled filter expires. Consuming loops then end, so treat the end of a stream you didn't close as a
failure and subscribe again. Events received before that can still be read.

A subscription or `FilterPoller` is delivered as a `ChannelReceiver` (from the channels library), which supports `map`,
`filter` and `mapNotNull`. In common code, consume it with the suspending `receive` / `forEachSuspend`, or convert it
with `asFlow()`. On JVM and Android it also has `forEach`, which **blocks** the calling thread, and `forEachAsync`, which
consumes on a background thread; you can pass the latter a custom thread factory, e.g. to spawn a virtual thread.

The `watch*` functions give the same stream over any transport by polling a server-side filter, so a common pattern is
to try `subscribe*` first and fall back to `watch*`.

## 💻 Example

```kotlin
// "http(s)://" gets an HttpClient transport, "ws(s)://" a WsClient
val provider = Provider.builder("<ws-url>").build().unwrap()

// each function returns an RpcRequest: send it on its own...
val blockNumber = provider.getBlockNumber().send().unwrap()

// ...or batch several into one JSON-RPC request
val (block, logs) = batchRequest(
    provider.getBlockWithTransactions(blockNumber),
    provider.getLogs(LogFilter {
        blockRange(blockNumber - 5, blockNumber) // both bounds inclusive
        topic0(Hash("0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef")) // ERC20 Transfer
    }),
).awaitSuspend().unwrap()

// failures are returned as values, never thrown
provider.getTransactionCount(Address("0x0000000000000000000000000000000000000000"), BlockId.LATEST)
    .send()
    .onFailure { err -> println("${err.code}: ${err.message}") }

// stream new block headers (WebSocket only; watchNewBlockHashes() polls a filter over any transport)
provider.subscribeNewHeads().send().unwrap().forEachSuspend { head -> println("block ${head.number}") }
```

## More

- [BatchRequests.kt](../examples/src/jvmSharedMain/kotlin/io/ethers/examples/batchrequests/BatchRequests.kt): typed
  `batchRequest` and a hand-built `BatchRpcRequest`.
- [BalanceTracker.kt](../examples/src/jvmSharedMain/kotlin/io/ethers/examples/balancetracker/BalanceTracker.kt): list
  batching, and `subscribeNewHeads` with a `watchNewBlockHashes` fallback.
- [SimulateBlockTransactions.kt](../examples/src/jvmSharedMain/kotlin/io/ethers/examples/batchrequests/SimulateBlockTransactions.kt):
  `traceCall` with a `MuxTracer` of `CallTracer` and `PrestateTracer`, and `sendAsync`.
- [TokenSwapWithEventListening.kt](../examples/src/jvmSharedMain/kotlin/io/ethers/examples/tokenswapwitheventlistening/TokenSwapWithEventListening.kt):
  event subscription with polling fallback, `forEachAsync`, and sending a transaction.
- Tests: [src/commonTest](src/commonTest/kotlin/io/ethers/providers) (builder, `callMany`, fee history,
  `fillTransaction`, tracing, `PendingTransaction`), [src/jvmSharedTest](src/jvmSharedTest/kotlin/io/ethers/providers)
  (blocking terminals).
- Related: [ethers-rpc](../ethers-rpc/README.md) (transport, batching, errors), [ethers-ens](../ethers-ens/README.md)
  (ENS names), [ethers-abi](../ethers-abi/README.md) (contract calls, events), [ethers-core](../ethers-core/README.md)
  (types), [ethers-signers](../ethers-signers/README.md) (signing).
