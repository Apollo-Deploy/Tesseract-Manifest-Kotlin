package com.apollodeploy.tesseract

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.serializer
import kotlin.reflect.KType

/** Converts kotlinx.serialization descriptors into sdk-manifold/v1 JSON Schema. */
@OptIn(ExperimentalSerializationApi::class)
class SchemaExtractor(
    private val externalTypeNames: Set<String> = emptySet(),
) {
    private val definitions = linkedMapOf<String, JsonObject>()
    private val definitionSources = mutableMapOf<String, String>()
    private val processing = mutableSetOf<String>()
    private val describing = mutableSetOf<String>()

    /**
     * Returns the schema for [type] and collects every named model it references.
     *
     * Named models become `$ref`s. Primitive, collection, and map roots remain inline,
     * preserving generic responses such as `List<Invoice>` and `Map<String, Int>`.
     */
    fun schemaFor(type: KType): JsonElement = descriptorToSchema(descriptorFor(type))

    fun definitions(): Map<String, JsonObject> = definitions.toMap()

    internal fun typeNameFor(type: KType): String = typeName(descriptorFor(type))

    private fun descriptorFor(type: KType): SerialDescriptor =
        try {
            serializer(type).descriptor
        } catch (error: SerializationException) {
            throw IllegalArgumentException(
                "$type must have a kotlinx.serialization serializer",
                error,
            )
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException(
                "$type cannot be represented by kotlinx.serialization",
                error,
            )
        }

    private fun SerialDescriptor.isNamedModel(): Boolean =
        isInline ||
            kind == SerialKind.ENUM ||
            kind == StructureKind.CLASS ||
            kind == StructureKind.OBJECT ||
            kind == PolymorphicKind.SEALED

    private fun typeName(descriptor: SerialDescriptor): String =
        descriptor.serialName.substringAfterLast('.').removeSuffix("?")

    private fun namedReference(descriptor: SerialDescriptor): JsonObject {
        val name = typeName(descriptor)

        // Keep definitions for externally owned models. TypeScript may import the
        // bare ref, while native targets can reuse the same manifest definition.
        ensureDefinition(descriptor, name)

        return if (name in externalTypeNames) {
            ref(name)
        } else {
            ref("#/definitions/$name")
        }
    }

    private fun ensureDefinition(
        descriptor: SerialDescriptor,
        name: String,
    ) {
        val serialName = descriptor.serialName.removeSuffix("?")
        val existingSource = definitionSources[name]
        require(existingSource == null || existingSource == serialName) {
            "Schema name collision: $existingSource and $serialName both resolve to $name"
        }
        if (name in definitions || name in processing) return

        definitionSources[name] = serialName
        processing += name
        try {
            definitions[name] = buildDefinition(descriptor)
        } finally {
            processing -= name
        }
    }

    private fun buildDefinition(descriptor: SerialDescriptor): JsonObject =
        when {
            descriptor.isInline ->
                descriptorToSchema(descriptor.getElementDescriptor(0)) as JsonObject

            descriptor.kind == SerialKind.ENUM -> enumSchema(descriptor)
            descriptor.kind == StructureKind.CLASS || descriptor.kind == StructureKind.OBJECT ->
                objectSchema(descriptor)

            descriptor.kind == PolymorphicKind.SEALED -> sealedSchema(descriptor)
            else -> descriptorToSchema(descriptor) as JsonObject
        }

    private fun objectSchema(descriptor: SerialDescriptor): JsonObject {
        val required = mutableListOf<String>()
        val properties =
            buildJsonObject {
                for (index in 0 until descriptor.elementsCount) {
                    val name = descriptor.getElementName(index)
                    if (!descriptor.isElementOptional(index)) required += name
                    put(name, descriptorToSchema(descriptor.getElementDescriptor(index)))
                }
            }

        return buildJsonObject {
            put("type", "object")
            put("properties", properties)
            if (required.isNotEmpty()) {
                put("required", JsonArray(required.map(::JsonPrimitive)))
            }
        }
    }

    fun descriptorToSchema(descriptor: SerialDescriptor): JsonElement {
        rejectDynamicJson(descriptor)

        val key = descriptorKey(descriptor)
        if (!describing.add(key)) {
            require(descriptor.isNamedModel()) {
                "Recursive unnamed schema ${descriptor.serialName} cannot be represented safely"
            }
            return namedReference(descriptor)
        }

        val schema =
            try {
                when (descriptor.kind) {
                    PrimitiveKind.STRING,
                    PrimitiveKind.CHAR,
                    -> stringSchema(descriptor)

                    PrimitiveKind.BYTE,
                    PrimitiveKind.SHORT,
                    PrimitiveKind.INT,
                    PrimitiveKind.LONG,
                    -> buildJsonObject { put("type", "integer") }

                    PrimitiveKind.FLOAT,
                    PrimitiveKind.DOUBLE,
                    -> buildJsonObject { put("type", "number") }

                    PrimitiveKind.BOOLEAN -> buildJsonObject { put("type", "boolean") }
                    SerialKind.ENUM -> enumSchema(descriptor)
                    StructureKind.LIST ->
                        buildJsonObject {
                            put("type", "array")
                            put("items", descriptorToSchema(descriptor.getElementDescriptor(0)))
                        }

                    StructureKind.MAP -> mapSchema(descriptor)
                    StructureKind.CLASS,
                    StructureKind.OBJECT,
                    PolymorphicKind.SEALED,
                    -> namedReference(descriptor)

                    PolymorphicKind.OPEN ->
                        throw unsupported(
                            descriptor,
                            "open polymorphism has no finite SDK model graph",
                        )

                    SerialKind.CONTEXTUAL ->
                        throw unsupported(
                            descriptor,
                            "contextual serializers do not expose a concrete wire schema",
                        )

                    else ->
                        throw unsupported(
                            descriptor,
                            "unsupported serializer kind ${descriptor.kind}",
                        )
                }
            } finally {
                describing -= key
            }

        if (!descriptor.isNullable || schema !is JsonObject) return schema
        return buildJsonObject {
            schema.forEach { (name, value) -> put(name, value) }
            put("nullable", true)
        }
    }

    private fun mapSchema(descriptor: SerialDescriptor): JsonObject {
        val keyDescriptor = descriptor.getElementDescriptor(0)
        require(keyDescriptor.kind == PrimitiveKind.STRING) {
            "${descriptor.serialName} uses ${keyDescriptor.serialName} map keys. " +
                "SDK JSON objects require Map<String, ConcreteType>."
        }

        return buildJsonObject {
            put("type", "object")
            put(
                "additionalProperties",
                descriptorToSchema(descriptor.getElementDescriptor(1)),
            )
        }
    }

    /** Dynamic JSON nodes erase the public contract before SDK generation begins. */
    private fun rejectDynamicJson(descriptor: SerialDescriptor) {
        val serialName = descriptor.serialName.removeSuffix("?")
        if (serialName in DYNAMIC_JSON_SERIAL_NAMES) {
            throw unsupported(
                descriptor,
                "dynamic JSON is not allowed in SDK contracts; " +
                    "replace it with a concrete @Serializable DTO",
            )
        }
    }

    private fun unsupported(
        descriptor: SerialDescriptor,
        reason: String,
    ): IllegalArgumentException =
        IllegalArgumentException(
            "Cannot generate an SDK schema for ${descriptor.serialName}: $reason",
        )

    private fun sealedSchema(descriptor: SerialDescriptor): JsonObject {
        val valueDescriptor =
            descriptor.elementNames
                .zip(descriptor.elementDescriptors)
                .firstOrNull { (name) -> name == "value" }
                ?.second

        val candidates =
            (valueDescriptor?.elementDescriptors?.toList().orEmpty() +
                descriptor.elementDescriptors)
                .filter { it.isNamedModel() }
                .filterNot { it.serialName == descriptor.serialName }
                .distinctBy { it.serialName }

        require(candidates.isNotEmpty()) {
            "Cannot generate an SDK schema for ${descriptor.serialName}: " +
                "sealed type has no concrete serializable variants"
        }

        return buildJsonObject {
            put(
                "oneOf",
                buildJsonArray {
                    candidates.forEach { add(namedReference(it)) }
                },
            )
        }
    }

    private fun enumSchema(descriptor: SerialDescriptor): JsonObject =
        buildJsonObject {
            put("type", "string")
            put(
                "enum",
                buildJsonArray {
                    for (index in 0 until descriptor.elementsCount) {
                        add(descriptor.getElementName(index))
                    }
                },
            )
        }

    private fun stringSchema(descriptor: SerialDescriptor): JsonObject =
        buildJsonObject {
            put("type", "string")
            formatFor(descriptor.serialName)?.let { put("format", it) }
        }

    private fun formatFor(serialName: String): String? =
        when (serialName.removeSuffix("?")) {
            "kotlin.time.Instant",
            "kotlinx.datetime.Instant",
            "java.time.Instant",
            "java.time.OffsetDateTime",
            "java.time.ZonedDateTime",
            "java.time.LocalDateTime",
            "kotlinx.datetime.LocalDateTime",
            -> "date-time"

            "java.time.LocalDate",
            "kotlinx.datetime.LocalDate",
            -> "date"

            "java.util.UUID",
            "kotlin.uuid.Uuid",
            -> "uuid"

            else -> null
        }

    private fun descriptorKey(descriptor: SerialDescriptor): String =
        buildString {
            append(descriptor.serialName)
            descriptor.elementDescriptors.forEach {
                append('<').append(it.serialName).append('>')
            }
        }

    private fun ref(value: String): JsonObject =
        buildJsonObject { put("\$ref", value) }

    private companion object {
        val DYNAMIC_JSON_SERIAL_NAMES =
            setOf(
                "kotlinx.serialization.json.JsonElement",
                "kotlinx.serialization.json.JsonObject",
                "kotlinx.serialization.json.JsonArray",
                "kotlinx.serialization.json.JsonPrimitive",
                "kotlinx.serialization.json.JsonLiteral",
                "kotlinx.serialization.json.JsonNull",
            )
    }
}
