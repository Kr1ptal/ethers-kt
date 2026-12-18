package io.ethers.abigen.plugin

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.gradle.api.internal.project.ProjectInternal
import org.gradle.testfixtures.ProjectBuilder
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.intellij.lang.annotations.Language
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import java.io.File

/**
 * A JVM application applying the plugin, with a contract ABI and EIP-712 types, whose `main` round-trips generated types
 * through `Json.encodeToString` and `decodeFromString` without naming their serializers.
 */
private class AbiConsumerBuild {
    val dir: File = ProjectBuilder.builder().build().layout.projectDirectory.asFile
    val generated = File(dir, "build/generated/source/ethers/main/kotlin/com/example")

    init {
        File(dir, "settings.gradle").writeText("rootProject.name = 'ethers-abigen-json-consumer'")
        write(
            "src/main/abi/com/example/Token.json",
            """
            [
              {"type": "event", "name": "Transfer", "anonymous": false, "inputs": [
                {"name": "from", "type": "address", "indexed": true}, {"name": "value", "type": "uint256", "indexed": false}
              ]},
              {"type": "error", "name": "Rejected", "inputs": [{"name": "reason", "type": "string"}]}
            ]
            """,
        )
        write("src/main/eip712/com/example/Orders.json", """{"Order": [{"name": "amount", "type": "uint256"}]}""")
        write(
            "src/main/kotlin/com/example/Main.kt",
            """
            package com.example

            import io.ethers.core.types.Address
            import io.ethers.core.types.Bytes
            import io.ethers.core.types.Hash
            import io.ethers.core.types.Log
            import io.github.artificialpb.bignum.BigInteger
            import kotlinx.serialization.json.Json

            fun main() {
                val orders = listOf(Orders.Order(BigInteger("1")))
                check(Json.decodeFromString<List<Orders.Order>>(Json.encodeToString(orders)) == orders)

                val error = Token.Rejected("no")
                check(Json.decodeFromString<Token.Rejected>(Json.encodeToString(error)) == error)

                val errors = listOf<Token.Error>(error)
                check(Json.decodeFromString<List<Token.Error>>(Json.encodeToString(errors)) == errors)

                val sender = Address("0x1111111111111111111111111111111111111111")
                val log = Log(sender, emptyList(), Bytes.EMPTY, Hash.ZERO, 1L, 2L, Hash.ZERO, 3, 4)
                val transfer = Token.Transfer(sender, BigInteger("2"), log)
                check(Json.decodeFromString<Token.Transfer>(Json.encodeToString(transfer)) == transfer)

                println("json: " + Json.encodeToString(orders) + " " + Json.encodeToString(error) + " " + Json.encodeToString(transfer))
            }
            """,
        )
        configure("kotlinxSerialization = true")
    }

    fun configure(extension: String) {
        val files = System.getProperty("ethers.consumerClasspath").split(File.pathSeparator).joinToString(", ") { "'${it.replace("\\", "/")}'" }

        @Language("gradle")
        val build = """
            plugins {
                id 'application'
                id 'org.jetbrains.kotlin.jvm'
                id 'io.kriptal.ethers.abigen-plugin'
            }

            repositories {
                mavenCentral()
            }

            dependencies {
                implementation files($files)
            }

            application {
                mainClass = 'com.example.MainKt'
            }

            ethersAbigen {
                $extension
            }
        """
        write("build.gradle", build)
    }

    fun runner(vararg args: String): GradleRunner = GradleRunner.create()
        .withProjectDir(dir)
        .withPluginClasspath()
        .withArguments(*args, "--stacktrace")
        .forwardOutput()

    private fun write(path: String, content: String) = File(dir, path).apply { parentFile.mkdirs() }.writeText(content.trimIndent())
}

class EthersAbigenSerializationTest : FunSpec({
    test("the one-line flag wires the serialization compiler plugin, so Json finds the generated serializers") {
        val output = AbiConsumerBuild().runner("run").build().output
        output shouldContain """json: [{"amount":"1"}] {"errorName":"Rejected","args":{"reason":"no"}} {"address":"0x1111111111111111111111111111111111111111","""
        output shouldContain ""","args":{"from":"0x1111111111111111111111111111111111111111","value":"2"}}"""
    }

    test("changing the flag regenerates, and without it neither contracts nor EIP-712 structs have a JSON form") {
        fun AbiConsumerBuild.haveJsonForm() = listOf("Token", "Orders").map { "JsonSerializer" in File(generated, "$it.kt").readText() }

        val build = AbiConsumerBuild()
        build.runner("ethersAbigen").build()
        build.haveJsonForm() shouldBe listOf(true, true)

        build.configure("")
        build.runner("ethersAbigen").build().task(":ethersAbigen")?.outcome shouldBe TaskOutcome.SUCCESS
        build.haveJsonForm() shouldBe listOf(false, false)
        build.generated.walk().filter { it.isFile }.none { "kotlinx.serialization" in it.readText() } shouldBe true
    }

    test("the subplugin applies when either extension enables it") {
        fun applicable(abigen: Boolean, solana: Boolean): Boolean {
            val project = ProjectBuilder.builder().build()
            listOf("org.jetbrains.kotlin.jvm", "io.kriptal.ethers.abigen-plugin").forEach(project.pluginManager::apply)
            project.extensions.getByType(EthersAbigenExtension::class.java).kotlinxSerialization.set(abigen)
            project.extensions.getByType(EthersSolanaIdlExtension::class.java).kotlinxSerialization.set(solana)
            (project as ProjectInternal).evaluate()
            val compilation = project.extensions.getByType(KotlinJvmProjectExtension::class.java).target.compilations.getByName("main")
            return project.plugins.getPlugin(KotlinxSerializationSubplugin::class.java).isApplicable(compilation)
        }
        applicable(abigen = true, solana = false) shouldBe true
        applicable(abigen = false, solana = true) shouldBe true
        applicable(abigen = false, solana = false) shouldBe false
    }
})
