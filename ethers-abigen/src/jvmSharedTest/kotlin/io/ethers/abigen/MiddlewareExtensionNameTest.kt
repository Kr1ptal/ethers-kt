package io.ethers.abigen

import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import io.kotest.matchers.shouldBe

class MiddlewareExtensionNameTest : FunSpec({
    context("lowercases the leading word or acronym of the contract name") {
        withData(
            nameFn = { (contractName, expected) -> "$contractName -> $expected" },
            // single leading capital
            "Functions" to "functions",
            "BeefyV1" to "beefyV1",
            "UniswapV2Pair" to "uniswapV2Pair",
            "Seaport_1_6" to "seaport_1_6",
            "A" to "a",
            // leading acronym, regression: only the first character used to be lowercased ("eRC20")
            "ERC20" to "erc20",
            "WETH9" to "weth9",
            "IERC20" to "ierc20",
            "ABI" to "abi",
            "ERC20Token" to "erc20Token",
            "ERC20_Mock" to "erc20_Mock",
            "ERC721A" to "erc721A",
            // the last capital of the run starts the next word
            "ENSRegistry" to "ensRegistry",
            "IUniswapV2Router" to "iUniswapV2Router",
            "USDCToken" to "usdcToken",
            // nothing to lowercase
            "aToken" to "aToken",
            "wstETH" to "wstETH",
            "_Internal" to "_Internal",
            "" to "",
        ) { (contractName, expected) ->
            AbiContractBuilder.middlewareExtensionName(contractName) shouldBe expected
        }
    }
})
