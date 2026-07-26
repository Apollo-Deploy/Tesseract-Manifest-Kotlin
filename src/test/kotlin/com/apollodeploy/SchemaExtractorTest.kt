package com.apollodeploy.tesseract

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.reflect.typeOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalStdlibApi::class)
class SchemaExtractorTest {
    @Serializable
    private data class User(
        val id: Long,
        val nullableButRequired: String?,
        val optional: String? = null,
        val roles: List<String> = emptyList(),
    )

    @JvmInline
    @Serializable
    private value class UserId(val value: String)

    @Serializable
    private data class JsonPayload(
        val value: JsonElement,
    )

    @Serializable
    private data class Card(
        val brand: String,
        val last4: String,
    )

    @Serializable
    private data class PaymentMethod(
        val id: String,
        val card: Card?,
    )

    @Serializable
    private data class PaymentMethodsResponse(
        val paymentMethods: Map<String, PaymentMethod>,
    )

    private class NotSerializable

    @Test
    fun `nullable properties remain required unless they have a default`() {
        val extractor = SchemaExtractor()
        extractor.schemaFor(typeOf<User>())

        val schema = extractor.definitions().getValue("User")
        val required = schema.getValue("required").jsonArray.map { it.jsonPrimitive.content }
        assertTrue("nullableButRequired" in required)
        assertFalse("optional" in required)
        assertEquals(
            "integer",
            schema.getValue("properties").jsonObject
                .getValue("id").jsonObject.getValue("type").jsonPrimitive.content,
        )
    }

    @Test
    fun `value classes become scalar aliases`() {
        val extractor = SchemaExtractor()
        extractor.schemaFor(typeOf<UserId>())

        assertEquals(
            "string",
            extractor.definitions().getValue("UserId").getValue("type").jsonPrimitive.content,
        )
    }

    @Test
    fun `generic root schemas preserve their item type`() {
        val extractor = SchemaExtractor()
        val schema = extractor.schemaFor(typeOf<List<User>>()).jsonObject

        assertEquals("array", schema.getValue("type").jsonPrimitive.content)
        assertEquals(
            "#/definitions/User",
            schema.getValue("items").jsonObject.getValue("\$ref").jsonPrimitive.content,
        )
    }

    @Test
    fun `dynamic json is rejected instead of erasing public models`() {
        val error = assertFailsWith<IllegalArgumentException> {
            SchemaExtractor().schemaFor(typeOf<JsonPayload>())
        }

        assertTrue(error.message.orEmpty().contains("JsonElement"))
        assertTrue(error.message.orEmpty().contains("concrete @Serializable DTO"))
    }

    @Test
    fun `typed maps retain their complete nested model graph`() {
        val extractor = SchemaExtractor()
        extractor.schemaFor(typeOf<PaymentMethodsResponse>())

        val definitions = extractor.definitions()
        assertTrue("PaymentMethodsResponse" in definitions)
        assertTrue("PaymentMethod" in definitions)
        assertTrue("Card" in definitions)

        val paymentMethods =
            definitions.getValue("PaymentMethodsResponse")
                .getValue("properties").jsonObject
                .getValue("paymentMethods").jsonObject
        assertEquals("object", paymentMethods.getValue("type").jsonPrimitive.content)
        assertEquals(
            "#/definitions/PaymentMethod",
            paymentMethods.getValue("additionalProperties").jsonObject
                .getValue("\$ref").jsonPrimitive.content,
        )
    }

    @Test
    fun `missing serializers fail with the concrete type`() {
        val error = assertFailsWith<IllegalArgumentException> {
            SchemaExtractor().schemaFor(typeOf<NotSerializable>())
        }
        assertTrue(error.message.orEmpty().contains("NotSerializable"))
    }
}
