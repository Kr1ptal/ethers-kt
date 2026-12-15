package io.ethers.abigen

import io.ethers.abigen.reader.JsonAbiReaderRegistry
import java.io.File

private const val EIP712_DIR_OPTION = "--eip712-dir="
private const val KOTLINX_SERIALIZATION_OPTION = "--kotlinx-serialization"

/**
 * Headless entry point for [AbiContractBuilder]: generates a contract wrapper for every JSON-ABI file in a
 * directory, plus the custom error loader tying them together. With `--eip712-dir=<dir>`, it also generates an
 * [EIP712TypesBuilder] wrapper for every EIP-712 types file in that directory. With `--kotlinx-serialization`, the
 * generated structs, events and custom errors get a kotlinx.serialization JSON form.
 *
 * ```
 * <abi-directory> <output-directory> <package-name> [loader-prefix] [--eip712-dir=<eip712-directory>] [--kotlinx-serialization]
 * ```
 *
 * The `io.kriptal.ethers.abigen-plugin` Gradle plugin is the supported way to generate wrappers during a build.
 * This exists for builds that cannot apply it - notably `ethers-abigen-kmp-test`, which generates into a
 * `commonMain` source set from the same Gradle build that defines the plugin, and so has to invoke the generator
 * as a plain JVM process.
 * */
fun main(args: Array<String>) {
    val eip712Dir = args.lastOrNull { it.startsWith(EIP712_DIR_OPTION) }?.let { File(it.removePrefix(EIP712_DIR_OPTION)) }
    val kotlinxSerialization = KOTLINX_SERIALIZATION_OPTION in args
    val positional = args.filterNot { it.startsWith(EIP712_DIR_OPTION) || it == KOTLINX_SERIALIZATION_OPTION }
    require(positional.size == 3 || positional.size == 4) {
        "Usage: <abi-directory> <output-directory> <package-name> [loader-prefix] " +
            "[$EIP712_DIR_OPTION<eip712-directory>] [$KOTLINX_SERIALIZATION_OPTION]"
    }

    val abiDir = File(positional[0])
    val outputDir = File(positional[1])
    val packageName = positional[2]
    val loaderPrefix = if (positional.size == 4) positional[3] else "Default"

    require(abiDir.isDirectory) { "Not a directory: $abiDir" }
    require(eip712Dir == null || eip712Dir.isDirectory) { "Not a directory: $eip712Dir" }

    outputDir.deleteRecursively()
    outputDir.mkdirs()

    val errorLoaderBuilder = ErrorLoaderBuilder(loaderPrefix, outputDir)

    for (abiFile in jsonFiles(abiDir)) {
        val abi = JsonAbiReaderRegistry.readAbiOrNull(abiFile.toURI().toURL())
            ?: throw IllegalArgumentException("Invalid ABI: ${abiFile.path}")

        val canonicalName = AbiContractBuilder(
            abiFile.name.removeSuffix(".json"),
            packageName,
            outputDir,
            abi,
            emptyMap(),
            generateMiddlewareExtensions = true,
            kotlinxSerialization = kotlinxSerialization,
        ).build(errorLoaderBuilder.canonicalName)

        errorLoaderBuilder.addContract(canonicalName)
    }

    errorLoaderBuilder.build()

    if (eip712Dir != null) {
        for (typesFile in jsonFiles(eip712Dir)) {
            val types = EIP712TypesBuilder.fromJson(typesFile.readText(), typesFile.path)
            EIP712TypesBuilder(typesFile.name.removeSuffix(".json"), packageName, outputDir, types, kotlinxSerialization).build()
        }
    }
}

// sorted so the generated loader lists contracts in a stable order, keeping the task output reproducible
private fun jsonFiles(dir: File): List<File> = dir.walkTopDown()
    .filter { it.isFile && it.extension == "json" }
    .sortedBy { it.name }
    .toList()
