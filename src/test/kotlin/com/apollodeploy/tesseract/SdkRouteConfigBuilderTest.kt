package com.apollodeploy.tesseract

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SdkRouteConfigBuilderTest {
    @Serializable
    private data class User(val id: String)

    @Test
    fun `builds typed route metadata`() {
        val config = SdkRouteConfigBuilder().apply {
            methodName = "listUsers"
            description = "Lists users"
            queryParam<Int>("limit")
            requiredHeader("X-Workspace-Id", "workspaceId")
            response<List<User>>(HttpStatusCode.OK)
            consumes(ContentType.Application.Json)
            produces(ContentType.Application.Json)
        }.build()

        assertEquals("listUsers", config.methodName)
        assertEquals(SchemaType.INTEGER, config.queryParams.getValue("limit").type)
        assertEquals("workspaceId", config.requiredHeaders.single().paramName)
        assertEquals(listOf("application/json"), config.consumes)
        assertEquals(listOf("application/json"), config.produces)
        val responseType = config.responses.single().type.toString()
        assertTrue(responseType.contains("List"))
        assertTrue(responseType.contains("User"))
        assertFalse(config.sse)
    }

    @Test
    fun `stream transport marks the route as SSE`() {
        val config = SdkRouteConfigBuilder().apply {
            transport = RequestTransport.STREAM
        }.build()

        assertTrue(config.sse)
    }

    @Test
    fun `multipart file configures a binary form field`() {
        val config =
            SdkRouteConfigBuilder().apply {
                multipartFile("file")
            }.build()

        assertEquals(RequestTransport.MULTIPART, config.transport)
        assertEquals(MultipartFileSpec(required = true), config.multipartFiles.getValue("file"))
    }
}
