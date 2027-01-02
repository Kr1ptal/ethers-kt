// SPDX-License-Identifier: MIT
pragma solidity ^0.8.13;

// The subset of IUniversalResolver used for resolution. It is a proxy with the same address on mainnet and Sepolia:
// https://etherscan.io/address/0xeEeEEEeE14D718C2B47D9923Deab1335E144EeEe
// https://docs.ens.domains/resolvers/universal
interface UniversalResolver {
    error ResolverNotFound(bytes name);
    error ResolverNotContract(bytes name, address resolver);
    error UnsupportedResolverProfile(bytes4 selector);
    error ResolverError(bytes errorData);
    error HttpError(uint16 status, string message);

    /**
     * Find the resolver of a DNS-encoded name. `offset` is where in `name` the name the resolver is set on starts.
     */
    function findResolver(bytes calldata name) external view returns (address resolver, bytes32 node, uint256 offset);

    /**
     * Resolve a DNS-encoded name. `data` is the ABI encoded call for the resolver (Eg, addr(bytes32), text(bytes32,string), etc).
     * The caller should support CCIP-Read (ERC-3668).
     */
    function resolve(bytes calldata name, bytes calldata data) external view returns (bytes memory result, address resolver);
}
