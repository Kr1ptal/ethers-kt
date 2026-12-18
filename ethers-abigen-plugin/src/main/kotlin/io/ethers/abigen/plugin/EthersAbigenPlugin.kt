package io.ethers.abigen.plugin

import io.ethers.abigen.plugin.task.EthersAbigenTask
import io.ethers.abigen.plugin.task.EthersSolanaIdlReportTask
import io.ethers.abigen.plugin.task.EthersSolanaIdlTask
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinProjectExtension
import org.slf4j.LoggerFactory

abstract class EthersAbigenPlugin : Plugin<Project> {
    private val logger = LoggerFactory.getLogger(EthersAbigenPlugin::class.java)

    override fun apply(target: Project) {
        val ext = target.extensions.create("ethersAbigen", EthersAbigenExtension::class.java)

        val abigenTask = target.tasks.register("ethersAbigen", EthersAbigenTask::class.java) {
            it.sourceProviders.set(ext.sourceProviders)
            it.eip712Sources.set(ext.eip712Sources)
            it.functionRenames.set(ext.functionRenames)
            it.generateMiddlewareExtensions.set(ext.generateMiddlewareExtensions)
            it.kotlinxSerialization.set(ext.kotlinxSerialization)
            it.outputDir.set(ext.outputDir)

            // Configure external properties only (internal properties are initialized in task)
            it.projectPath.convention(target.path)
        }

        val solanaExt = target.extensions.create("ethersSolanaIdl", EthersSolanaIdlExtension::class.java)
        val solanaTask = target.tasks.register("ethersSolanaIdl", EthersSolanaIdlTask::class.java) {
            it.sources.set(solanaExt.sources)
            it.programAddresses.set(solanaExt.programAddresses)
            it.seedByteOrders.set(solanaExt.seedByteOrders)
            it.kotlinxSerialization.set(solanaExt.kotlinxSerialization)
            it.outputDir.set(solanaExt.outputDir)
            it.strict.set(solanaExt.strict)
        }
        val solanaReport = target.tasks.register("ethersSolanaIdlReport", EthersSolanaIdlReportTask::class.java) {
            it.reportFile.set(solanaTask.flatMap { task -> task.reportFile })
        }
        solanaTask.configure { it.finalizedBy(solanaReport) }
        val generators = listOf(abigenTask, solanaTask)
        // the generated sources only, without the generator's report
        val generatedSources = listOf(abigenTask, solanaTask.flatMap { it.destinationDir })

        // applied unconditionally: the Kotlin Gradle plugin collects compiler plugins before this plugin's afterEvaluate
        // runs, and the subplugin reads `kotlinxSerialization` only when the compilations are configured
        target.pluginManager.apply(KotlinxSerializationSubplugin::class.java)

        target.afterEvaluate {
            val kotlinCompileTasks = target.tasks.names.filter { it.contains("compile") && it.contains("Kotlin") }

            if (kotlinCompileTasks.isEmpty()) {
                throw GradleException("No Kotlin compile tasks found in project. Apply one of the Kotlin plugins to the project if you want to use the abigen plugin.")
            }

            kotlinCompileTasks.forEach { taskName ->
                target.tasks.named(taskName).configure { it.dependsOn(generators) }
            }

            runCatching { target.extensions.getByType(KotlinMultiplatformExtension::class.java) }
                .onSuccess {
                    logger.info("Running in environment: ${it.javaClass.simpleName}")

                    // Add only to commonMain — it's automatically visible to all platform source sets (jvmMain, etc.)
                    val sourceSet = it.sourceSets.getByName("commonMain")
                    logger.info("Adding generated abi wrappers and program bindings as source to '${sourceSet.name}' SourceSet")

                    generatedSources.forEach { sources -> sourceSet.kotlin.srcDir(sources) }
                    return@afterEvaluate
                }

            runCatching { target.extensions.getByType(KotlinAndroidProjectExtension::class.java) }
                .onSuccess {
                    logger.info("Running in environment: ${it.javaClass.simpleName}")

                    val sourceSet = it.sourceSets.getByName("main")
                    logger.info("Adding generated abi wrappers and program bindings as source to '${sourceSet.name}' SourceSet")

                    generatedSources.forEach { sources -> sourceSet.kotlin.srcDir(sources) }
                    return@afterEvaluate
                }

            runCatching { target.extensions.getByType(KotlinProjectExtension::class.java) }
                .onSuccess {
                    logger.info("Running in environment: ${it.javaClass.simpleName}")

                    val sourceSet = it.sourceSets.getByName("main")
                    logger.info("Adding generated abi wrappers and program bindings as source to '${sourceSet.name}' SourceSet")

                    generatedSources.forEach { sources -> sourceSet.kotlin.srcDir(sources) }
                    return@afterEvaluate
                }

            throw GradleException("No Kotlin source sets found in project. Apply one of the Kotlin plugins to use this abigen plugin. If you have a kotlin plugin applied and see this issue, report it at 'https://github.com/Kr1ptal/ethers-kt/issues' and include your gradle build file")
        }
    }
}
