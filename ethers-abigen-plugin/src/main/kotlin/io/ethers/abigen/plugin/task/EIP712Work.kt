package io.ethers.abigen.plugin.task

import io.ethers.abigen.EIP712TypesBuilder
import io.ethers.abigen.plugin.source.EIP712Source
import org.gradle.api.GradleException
import org.gradle.api.provider.Property
import org.gradle.workers.WorkAction
import org.gradle.workers.WorkParameters
import org.slf4j.LoggerFactory
import java.io.File

/**
 * Work action which generates Kotlin structs for a single EIP-712 types file.
 * */
abstract class EIP712Work : WorkAction<EIP712Work.Parameters> {
    private val logger = LoggerFactory.getLogger(EIP712Work::class.java)

    override fun execute() {
        val source = parameters.types.get()

        logger.info("Generating Kotlin EIP-712 structs for ${source.wrapperName} from $source")
        try {
            val types = EIP712TypesBuilder.fromJson(source.typesUrl.readText(), source.toString())
            EIP712TypesBuilder(
                source.wrapperName,
                source.destinationPackage,
                parameters.destination.get(),
                types,
                parameters.kotlinxSerialization.get(),
            ).build()
        } catch (e: IllegalArgumentException) {
            throw GradleException("Failed to generate EIP-712 structs: ${e.message}", e)
        }
    }

    // all parameters need to be serializable
    interface Parameters : WorkParameters {
        val types: Property<EIP712Source>
        val destination: Property<File>
        val kotlinxSerialization: Property<Boolean>
    }
}
