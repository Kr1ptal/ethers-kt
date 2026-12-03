package io.ethers.abigen

import io.ethers.abigen.reader.JsonAbiReaderRegistry
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import io.kotest.matchers.string.shouldContain
import java.io.File
import java.nio.file.Files

class MiddlewareExtensionNameTest : FunSpec({
    val packageName = "io.ethers.abigen.naming"
    val abi = JsonAbiReaderRegistry.readAbiOrNull(MiddlewareExtensionNameTest::class.java.getResource("/abi/ERC20.json")!!)!!

    val outputDir = Files.createTempDirectory("abigen-extension-name").toFile()
    afterSpec { outputDir.deleteRecursively() }

    context("extension property lowercases the leading word or acronym of the contract name") {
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
        ) { (contractName, expected) ->
            AbiContractBuilder(
                contractName,
                packageName,
                outputDir,
                abi,
                emptyMap(),
                generateMiddlewareExtensions = true,
            ).build()

            val generated = File(outputDir, "${packageName.replace('.', '/')}/$contractName.kt").readText()

            generated shouldContain "public val Middleware.$expected: ${contractName}Scope\n"
        }
    }
})
