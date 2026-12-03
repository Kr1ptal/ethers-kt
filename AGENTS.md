# AGENTS.md

Guidance for AI coding agents working with this repository.

## Using ethers-kt in another project

Looking for whether or how ethers-kt supports something? Start with the **"Where to find things"** table in
[README.md](README.md#-where-to-find-things), which maps each feature to its module, package and entry point. Features
are not always in the module you would check first - EIP-712 typed data signing is in `ethers-abi`
(`io.ethers.abi.eip712`), not `ethers-signers`. Search the whole repository before concluding that something is not
supported.

Each module has its own `README.md` with code examples, runnable examples are in
[examples](examples/src/jvmSharedMain/kotlin/io/ethers/examples), and [llms.txt](llms.txt) indexes all of them.

## Contributing to ethers-kt

Build commands, module structure, testing and code style rules are in [CLAUDE.md](CLAUDE.md). They apply to every
agent, not only Claude Code.
