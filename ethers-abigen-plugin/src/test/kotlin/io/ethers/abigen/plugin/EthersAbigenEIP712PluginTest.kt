package io.ethers.abigen.plugin

import io.ethers.abigen.plugin.task.EthersAbigenTask
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.gradle.testfixtures.ProjectBuilder
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.intellij.lang.annotations.Language
import java.io.File

private const val TASK = "ethersAbigen"
private const val OUTPUT_DIR = "generated/source/ethers/main/kotlin"

@Language("json")
private val ORDERS = """
    {
      "primaryType": "Order",
      "types": {
        "EIP712Domain": [{"name": "name", "type": "string"}, {"name": "chainId", "type": "uint256"}],
        "Order": [{"name": "maker", "type": "address"}, {"name": "amount", "type": "uint256"}],
        "TypedDataSign": [{"name": "contents", "type": "Order"}, {"name": "salt", "type": "bytes32"}]
      },
      "domain": {"name": "Exchange", "chainId": 1},
      "message": {"maker": "0x0000000000000000000000000000000000000000", "amount": "1"}
    }
""".trimIndent()

/** A Gradle build applying the plugin, with optional EIP-712 types and ABIs. */
private class EIP712Build(extension: String = "") {
    val dir: File = ProjectBuilder.builder().build().layout.projectDirectory.asFile
    val outputDir = File(dir, "build/$OUTPUT_DIR")

    init {
        @Language("gradle")
        val settings = """
            rootProject.name = 'ethers-abigen-eip712-plugin-test'

            buildCache {
                local {
                    directory '${File(dir, "local-build-cache").toURI()}'
                }
            }
        """.trimIndent()
        File(dir, "settings.gradle").writeText(settings)

        @Language("gradle")
        val build = """
            plugins {
                id 'base'
                id 'org.jetbrains.kotlin.jvm'
                id 'io.kriptal.ethers.abigen-plugin'
            }

            ethersAbigen {
                $extension
            }
        """.trimIndent()
        File(dir, "build.gradle").writeText(build)
    }

    fun write(path: String, content: String) {
        File(dir, path).apply { parentFile.mkdirs() }.writeText(content)
    }

    fun copyAbi(path: String) {
        File(EthersAbigenPlugin::class.java.getResource("/abi/io/ethers/contracts/QuoterV2.json")!!.toURI())
            .copyTo(File(dir, path), overwrite = true)
    }

    /** Generated files, except the custom error loader, whose name the generator numbers per JVM. */
    fun generatedFiles(): List<String> = outputDir.walkTopDown()
        .filter(File::isFile)
        .map { it.relativeTo(outputDir).invariantSeparatorsPath }
        .filterNot { it.startsWith("io/ethers/abigen/loaders/") }
        .sorted()
        .toList()

    fun runner(vararg args: String): GradleRunner = GradleRunner.create()
        .withProjectDir(dir)
        .withPluginClasspath()
        .withArguments(*args, "--build-cache", "--stacktrace")
        .forwardOutput()

    fun outcome(vararg args: String): TaskOutcome? = runner(*args).build().task(":$TASK")?.outcome
}

class EthersAbigenEIP712PluginTest : FunSpec({
    test("EIP-712 sources default to src/main/eip712 and are passed to the task") {
        val project = ProjectBuilder.builder().build()
        project.plugins.apply("org.jetbrains.kotlin.jvm")
        project.plugins.apply("io.kriptal.ethers.abigen-plugin")

        val ext = project.extensions.getByType(EthersAbigenExtension::class.java)
        ext.eip712Sources.get().single().sourceDirectory.get().asFile shouldBe project.file("src/main/eip712")

        val task = project.tasks.withType(EthersAbigenTask::class.java).single()
        task.eip712Sources.get() shouldBe ext.eip712Sources.get()
    }

    test("generates structs from the default directory, without any ABI directory") {
        val build = EIP712Build()
        build.write("src/main/eip712/io/ethers/orders/Orders.json", ORDERS)

        build.outcome(TASK) shouldBe TaskOutcome.SUCCESS

        build.generatedFiles() shouldContainExactly listOf(
            "io/ethers/orders/Orders.kt",
        )
        val generated = File(build.outputDir, "io/ethers/orders/Orders.kt").readText()
        generated shouldContain "package io.ethers.orders"
        generated shouldContain "public object Orders"
        generated shouldContain "public data class Order("
        generated shouldContain "public data class TypedDataSign("
        generated shouldContain "public val contents: Order"
        generated.contains("EIP712Domain(") shouldBe false
    }

    test("is skipped without ABIs or EIP-712 types, as before") {
        EIP712Build().outcome(TASK) shouldBe TaskOutcome.NO_SOURCE
    }

    test("generates ABI wrappers and EIP-712 structs in the same task and output directory") {
        val build = EIP712Build()
        build.copyAbi("src/main/abi/io/ethers/tokens/ERC20.json")
        build.write("src/main/eip712/io/ethers/tokens/Permits.json", """{"Permit":[{"name":"owner","type":"address"}]}""")

        build.outcome(TASK) shouldBe TaskOutcome.SUCCESS

        build.generatedFiles() shouldContainExactly listOf(
            "io/ethers/tokens/ERC20.kt",
            "io/ethers/tokens/Permits.kt",
        )
    }

    test("custom directory with a package override, up-to-date and cached until the types change") {
        val build = EIP712Build("eip712DirectorySource('typed-data') { packageOverride = 'io.ethers.signing' }")
        build.write("typed-data/Orders.json", ORDERS)

        build.outcome(TASK) shouldBe TaskOutcome.SUCCESS
        build.generatedFiles() shouldContainExactly listOf(
            "io/ethers/signing/Orders.kt",
        )

        // the default directory is still read alongside the custom one
        build.write("src/main/eip712/io/ethers/auth/ClobAuth.json", """{"ClobAuth":[{"name":"address","type":"address"}]}""")
        build.outcome(TASK) shouldBe TaskOutcome.SUCCESS
        build.generatedFiles() shouldContainExactly listOf("io/ethers/auth/ClobAuth.kt", "io/ethers/signing/Orders.kt")

        build.outcome(TASK) shouldBe TaskOutcome.UP_TO_DATE
        build.outcome("clean", TASK) shouldBe TaskOutcome.FROM_CACHE

        build.write("typed-data/Orders.json", """{"Fill":[{"name":"amount","type":"uint256"}]}""")
        build.outcome(TASK) shouldBe TaskOutcome.SUCCESS
        File(build.outputDir, "io/ethers/signing/Orders.kt").readText() shouldContain "public data class Fill("
    }

    test("invalid types fail the build, naming the file, struct and field") {
        val build = EIP712Build()
        build.write("src/main/eip712/Orders.json", """{"Fill":[{"name":"order","type":"Order"}]}""")

        val result = build.runner(TASK).buildAndFail()

        result.output shouldContain "Failed to generate EIP-712 structs"
        result.output shouldContain "Orders.json: EIP-712 type 'Fill', field 'order': unknown type 'Order'"
    }

    test("malformed JSON fails the build, naming the file") {
        val build = EIP712Build()
        build.write("src/main/eip712/Orders.json", """{"Order":[""")

        val result = build.runner(TASK).buildAndFail()

        result.output shouldContain "Orders.json: malformed JSON"
    }

    test("an EIP-712 file named like a contract of the same package fails instead of overwriting it") {
        val build = EIP712Build()
        build.copyAbi("src/main/abi/io/ethers/tokens/ERC20.json")
        build.write("src/main/eip712/io/ethers/tokens/ERC20.json", """{"Permit":[{"name":"owner","type":"address"}]}""")

        val result = build.runner(TASK).buildAndFail()

        result.output shouldContain "generate io.ethers.tokens.ERC20, rename one of them or move it to another package"
    }
})
