package io.ethers.abigen

import com.squareup.kotlinpoet.ANY
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LIST
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.WildcardTypeName
import com.squareup.kotlinpoet.asClassName
import com.squareup.kotlinpoet.joinToCode
import io.ethers.abi.AbiJsonSerializer
import io.ethers.abi.StructJsonSerializer
import kotlinx.serialization.Serializable
import kotlin.reflect.KClass

/**
 * Name of the serializer nested in each class. Generated classes must not share it, or references to them from within
 * another class would resolve to that class's serializer.
 * */
internal const val JSON_SERIALIZER = "JsonSerializer"

/**
 * Adds the kotlinx.serialization JSON form to generated classes: a nested `JsonSerializer` object extending the matching
 * [AbiJsonSerializer], and a `@Serializable` annotation naming it. `io.ethers.abi.AbiJson` has the conversions, driven
 * by the ABI types of the class's factory, which is its companion object.
 * */
internal object JsonFormFactory {
    /**
     * Add the JSON form to struct [name].
     * */
    fun addStructJsonForm(builder: TypeSpec.Builder, name: ClassName, serialName: String) {
        val serializer = serializer(name, StructJsonSerializer::class)
            .addSuperclassConstructorParameter("%S", serialName)
            .addSuperclassConstructorParameter("%T", name)
        add(builder, name, serializer)
    }

    /**
     * Add the JSON form to event or custom error [name], whose ABI arguments [inputs] are held by [properties].
     * */
    fun addArgumentsJsonForm(
        builder: TypeSpec.Builder,
        name: ClassName,
        serialName: String,
        superclass: KClass<out AbiJsonSerializer<*>>,
        inputs: List<AbiTypeParameter>,
        properties: List<ParameterSpec>,
    ) {
        // the ABI name, rather than that of a property renamed to avoid a clash. An unnamed argument has none, so it
        // shares the positional name of its property
        val names = inputs.mapIndexed { i, input -> CodeBlock.of("%S", input.name.ifBlank { properties[i].name }) }
        val serializer = serializer(name, superclass)
            .addSuperclassConstructorParameter("%S", serialName)
            .addSuperclassConstructorParameter("%T", name)
            .addSuperclassConstructorParameter("%L", listOf(names))
            .addFunction(
                FunSpec.builder("toTuple")
                    .addModifiers(KModifier.OVERRIDE)
                    .addParameter("value", name)
                    .returns(LIST.parameterizedBy(ANY))
                    .addStatement("return %L", listOf(properties.map { CodeBlock.of("value.%N", it) }))
                    .build(),
            )
        add(builder, name, serializer)
    }

    /**
     * Add the JSON form to sealed class [name], which delegates to the one of each of its [subclasses].
     *
     * @param superclass type of the serializer.
     * @param subclassSerializer type of the serializers of [subclasses].
     * */
    fun addSealedJsonForm(
        builder: TypeSpec.Builder,
        name: ClassName,
        serialName: String,
        superclass: KClass<out AbiJsonSerializer<*>>,
        subclassSerializer: KClass<out AbiJsonSerializer<*>>,
        subclasses: List<ClassName>,
    ) {
        val serializers = subclasses.map { it.nestedClass(JSON_SERIALIZER) }
        val branches = CodeBlock.builder().beginControlFlow("return when (value)")
        subclasses.forEachIndexed { i, subclass -> branches.addStatement("is %T -> %T", subclass, serializers[i]) }

        val serializer = serializer(name, superclass)
            .addSuperclassConstructorParameter("%S", serialName)
            .addSuperclassConstructorParameter("%L", listOf(serializers.map { CodeBlock.of("%T", it) }))
            .addFunction(
                FunSpec.builder("serializerOf")
                    .addModifiers(KModifier.OVERRIDE)
                    .addParameter("value", name)
                    .returns(subclassSerializer.asClassName().parameterizedBy(WildcardTypeName.producerOf(name)))
                    .addCode(branches.endControlFlow().build())
                    .build(),
            )
        add(builder, name, serializer)
    }

    private fun serializer(name: ClassName, superclass: KClass<*>): TypeSpec.Builder {
        return TypeSpec.objectBuilder(JSON_SERIALIZER)
            .addKdoc("The JSON form of [%T], as `io.ethers.abi.AbiJson` describes.", name)
            .superclass(superclass.asClassName().parameterizedBy(name))
    }

    private fun add(builder: TypeSpec.Builder, name: ClassName, serializer: TypeSpec.Builder) {
        builder.addAnnotation(
            AnnotationSpec.builder(Serializable::class)
                .addMember("with = %T::class", name.nestedClass(JSON_SERIALIZER))
                .build(),
        )
        builder.addType(serializer.build())
    }

    private fun listOf(elements: List<CodeBlock>): CodeBlock {
        return if (elements.isEmpty()) CodeBlock.of("emptyList()") else elements.joinToCode(", ", "listOf(", ")")
    }
}
