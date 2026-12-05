package io.ethers.abigen.plugin.source

import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileTree
import org.gradle.api.provider.Property
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.SkipWhenEmpty
import java.io.File
import java.io.Serializable
import java.net.URL

/**
 * Reads EIP-712 typed-data definitions (`*.json`) from a directory: either a full typed-data document, as passed to
 * `eth_signTypedData_v4`, or a bare `types` object. Each file generates one object named after the file, with a struct
 * class nested in it for every type, e.g. `PolymarketOrders.json` -> `PolymarketOrders.Order`.
 *
 * The directory structure will be used to determine the package name of the generated Kotlin files, unless
 * [packageOverride] is set.
 * */
abstract class EIP712DirectorySource {
    /**
     * Provide a custom package name for the generated Kotlin files. If not set, the package name will be
     * derived from the directory structure.
     * */
    @get:Optional
    @get:Input
    abstract val packageOverride: Property<String>

    /**
     * Directory containing the EIP-712 type files. Path is relative to the project root directory. A missing directory
     * contains no types.
     * */
    @get:Internal
    abstract val sourceDirectory: DirectoryProperty

    /**
     * The EIP-712 type files in [sourceDirectory].
     * */
    @get:SkipWhenEmpty
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    @get:InputFiles
    val typeFiles: FileTree
        get() = sourceDirectory.asFileTree.matching { it.include("**/*.json") }

    /**
     * Returns the EIP-712 type files in [sourceDirectory], in a stable order.
     * */
    @Internal
    fun getSources(): List<EIP712Source> {
        val dir = sourceDirectory.get().asFile
        if (!dir.isDirectory) return emptyList()
        return dir.walkTopDown()
            .filter { it.isFile && it.extension == "json" }
            .sortedBy { it.relativeTo(dir).invariantSeparatorsPath }
            .map { file ->
                val destinationPackage = DirectorySourceProvider.destinationPackage(dir, file, packageOverride.orNull, DEFAULT_PACKAGE)
                EIP712Source(file.nameWithoutExtension, destinationPackage, file.toURI().toURL())
            }
            .toList()
    }

    companion object {
        // the same as for ABI sources, so the structs are generated next to the contract wrappers by default
        private const val DEFAULT_PACKAGE = "io.ethers.abigen.generated"
    }
}

/**
 * A single EIP-712 types file, generated into the [wrapperName] object of [destinationPackage].
 * */
data class EIP712Source(
    val wrapperName: String,
    val destinationPackage: String,
    val typesUrl: URL,
) : Serializable {
    /** The types file's path. */
    override fun toString(): String = File(typesUrl.toURI()).path

    companion object {
        @Transient
        @Suppress("ConstPropertyName")
        private const val serialVersionUID = 5208712712712L
    }
}
