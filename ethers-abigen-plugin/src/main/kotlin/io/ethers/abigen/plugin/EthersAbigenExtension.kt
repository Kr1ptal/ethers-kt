package io.ethers.abigen.plugin

import io.ethers.abigen.plugin.source.AbiSourceProvider
import io.ethers.abigen.plugin.source.DirectorySourceProvider
import io.ethers.abigen.plugin.source.EIP712DirectorySource
import io.ethers.abigen.plugin.source.FoundrySourceProvider
import io.ethers.abigen.reader.JsonAbiReader
import io.ethers.abigen.reader.JsonAbiReaderRegistry
import org.gradle.api.Action
import org.gradle.api.Project
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property

abstract class EthersAbigenExtension(private val project: Project) {
    private val factory = project.objects

    /**
     * Directory where the generated Kotlin files will be placed. Path is relative to the project build directory.
     *
     * Default value is `generated/source/ethers/main/kotlin`.
     * */
    val outputDir: Property<String> = factory.property(String::class.java).convention(
        "generated/source/ethers/main/kotlin",
    )

    /**
     * ABI source providers. ABIs returned by these providers will be used to generate contract wrappers.
     *
     * Default list contains [directorySource] provider for `src/main/abi`.
     * */
    val sourceProviders: ListProperty<AbiSourceProvider> =
        factory.listProperty(AbiSourceProvider::class.java).convention(
            listOf(createDirectorySourceProvider("src/main/abi")),
        )

    /**
     * EIP-712 type sources. Every typed-data JSON file found by these sources generates Kotlin structs, see
     * [EIP712DirectorySource].
     *
     * Default list contains [eip712DirectorySource] for `src/main/eip712`, which [eip712DirectorySource] adds to. Set
     * the list to replace it. A missing directory contains no types.
     * */
    val eip712Sources: ListProperty<EIP712DirectorySource> =
        factory.listProperty(EIP712DirectorySource::class.java).value(
            listOf(createEIP712DirectorySource("src/main/eip712")),
        )

    /**
     * Remapping of function names. This is useful when the ABI contains functions names that produce optimized
     * selectors (e.g. all zeros), and are not particularly readable.
     *
     * Default value is empty map.
     * */
    val functionRenames: MapProperty<String, String> =
        project.objects.mapProperty(String::class.java, String::class.java)
            .convention(emptyMap())

    /**
     * Whether to generate `@JvmInline value class` scope types and `Middleware` extension properties for each
     * contract. When enabled, contracts can be called via `provider.contractName.functionName(address, ...)`.
     *
     * Default value is `false`.
     * */
    val generateMiddlewareExtensions: Property<Boolean> = factory.property(Boolean::class.java).convention(false)

    /**
     * Generate a JSON form for the value types of every contract and EIP-712 types file: structs, events and custom
     * errors get a nested kotlinx.serialization `JsonSerializer`, which their `@Serializable` annotation names. It is
     * separate from the ABI encoding, which does not change. The generated code compiles against the
     * kotlinx.serialization runtime, which `ethers-abi` already depends on, and the kotlinx.serialization compiler plugin
     * is added to the project's Kotlin compilations at the project's Kotlin version, so `Json.encodeToString(value)`
     * finds the serializers. A project that applies `org.jetbrains.kotlin.plugin.serialization` itself keeps it, see
     * [KotlinxSerializationSubplugin]. `io.ethers.abi.AbiJson` documents the JSON representation.
     *
     * Default value is `false`, which keeps the wrappers without a JSON form.
     * */
    val kotlinxSerialization: Property<Boolean> = factory.property(Boolean::class.java).convention(false)

    /**
     * Add additional [JsonAbiReader] to the registry, which will be used to read ABI files.
     * */
    fun abiReader(reader: JsonAbiReader) {
        JsonAbiReaderRegistry.appendReader(reader)
    }

    /**
     * Add directory source provider. Paths are relative to the project root directory.
     * */
    @JvmOverloads
    fun directorySource(path: String, action: Action<in DirectorySourceProvider>? = null) {
        val source = createDirectorySourceProvider(path)
        action?.execute(source)
        sourceProviders.add(source)
    }

    private fun createDirectorySourceProvider(path: String): DirectorySourceProvider {
        val source = factory.newInstance(DirectorySourceProvider::class.java)
        source.sourceDirectory.set(project.layout.projectDirectory.dir(path))
        return source
    }

    /**
     * Add EIP-712 directory source, in addition to the default `src/main/eip712` one. Paths are relative to the project
     * root directory.
     * */
    @JvmOverloads
    fun eip712DirectorySource(path: String, action: Action<in EIP712DirectorySource>? = null) {
        val source = createEIP712DirectorySource(path)
        action?.execute(source)
        eip712Sources.add(source)
    }

    private fun createEIP712DirectorySource(path: String): EIP712DirectorySource {
        val source = factory.newInstance(EIP712DirectorySource::class.java)
        source.sourceDirectory.set(project.layout.projectDirectory.dir(path))
        return source
    }

    /**
     * Add foundry source provider which automatically builds the project using Foundry and reads the ABI files from
     * the output directory.
     *
     * Foundry root directory defaults to `src/main/solidity`, but can be changed by setting
     * [FoundrySourceProvider.foundryRoot].
     * */
    @JvmOverloads
    fun foundrySource(destinationPackage: String, action: Action<in FoundrySourceProvider>? = null) {
        val source = createFoundrySourceProvider(destinationPackage)
        action?.execute(source)
        sourceProviders.add(source)
    }

    private fun createFoundrySourceProvider(destinationPackage: String): FoundrySourceProvider {
        val source = factory.newInstance(FoundrySourceProvider::class.java)
        source.destinationPackage.set(destinationPackage)
        return source
    }
}
