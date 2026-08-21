package com.apollodeploy.tesseract

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import kotlin.reflect.typeOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalStdlibApi::class)
class ManifestBuilderTest {
    @Serializable
    private data class User(val id: String)

    @Test
    fun `emits current Tesseract manifest fields`() {
        val route = RegisteredSdkRoute(
            url = "/v1/users/:userId",
            method = "GET",
            pathParamNames = listOf("userId"),
            config = SdkRouteConfig(
                operationId = "getUser",
                methodName = "findUser",
                description = "Fetches one user",
                internal = true,
                timeoutMs = 2_500,
                pathParams = mapOf("userId" to ParameterSpec(SchemaType.STRING, required = true)),
                queryParams = mapOf("include" to ParameterSpec(SchemaType.STRING)),
                requiredHeaders = listOf(RequiredHeaderSpec("X-Workspace-Id", "workspaceId")),
                responses = listOf(ResponseSpec(200, typeOf<User>())),
            ),
        )

        val manifest = ManifestBuilder.build(
            routes = listOf(route),
            info = ManifestInfo(
                title = "Example API",
                version = "0.0.9",
                versionBump = VersionBump.MINOR,
                baseUrl = "https://api.example.com",
            ),
            domains = listOf(
                DomainRegistration(
                    prefix = "/v1/users",
                    domain = "users",
                    fileName = "users-api",
                    description = "User management",
                    stability = DomainStability.EXPERIMENTAL,
                ),
            ),
        )

        val info = manifest.getValue("info").jsonObject
        assertEquals("minor", info.getValue("versionBump").jsonPrimitive.content)

        val domain = manifest.getValue("domains").jsonArray.single().jsonObject
        assertEquals("users-api", domain.getValue("fileName").jsonPrimitive.content)
        assertEquals("User management", domain.getValue("description").jsonPrimitive.content)
        assertEquals("experimental", domain.getValue("stability").jsonPrimitive.content)

        val emittedRoute = domain.getValue("routes").jsonArray.single().jsonObject
        assertEquals("/:userId", emittedRoute.getValue("url").jsonPrimitive.content)
        val sdk = emittedRoute.getValue("sdk").jsonObject
        assertEquals("findUser", sdk.getValue("methodName").jsonPrimitive.content)
        assertEquals(2_500, sdk.getValue("timeout").jsonPrimitive.int)

        val definitions = manifest.getValue("definitions").jsonObject
        assertTrue("User" in definitions)
    }

    @Test
    fun `keeps definitions for external models`() {
        val route = RegisteredSdkRoute(
            url = "/users",
            method = "GET",
            pathParamNames = emptyList(),
            config = SdkRouteConfig(
                responses = listOf(ResponseSpec(200, typeOf<List<User>>())),
            ),
        )

        val manifest = ManifestBuilder.build(
            routes = listOf(route),
            info = ManifestInfo("Example", "1.0.0"),
            schemaPackage = SchemaPackageConfig(
                name = "@apollo-deploy/schemas",
                types = setOf(typeOf<User>()),
            ),
        )

        val response = manifest["domains"]!!.jsonArray.single().jsonObject
            .getValue("routes").jsonArray.single().jsonObject
            .getValue("schema").jsonObject
            .getValue("response").jsonObject
            .getValue("200").jsonObject

        assertEquals("array", response.getValue("type").jsonPrimitive.content)
        assertEquals("User", response.getValue("items").jsonObject.getValue("\$ref").jsonPrimitive.content)
        assertTrue("User" in manifest.getValue("definitions").jsonObject)
    }

    @Test
    fun `emits multipart binary file request schema`() {
        val route =
            RegisteredSdkRoute(
                url = "/projects/:projectId/dmarc/imports",
                method = "POST",
                pathParamNames = listOf("projectId"),
                config =
                    SdkRouteConfigBuilder().apply {
                        operationId = "importDmarcReports"
                        multipartFile("file")
                    }.build(),
            )

        val manifest =
            ManifestBuilder.build(
                routes = listOf(route),
                info = ManifestInfo("Signal", "1.0.0"),
            )
        val emittedRoute =
            manifest.getValue("domains").jsonArray.single().jsonObject
                .getValue("routes").jsonArray.single().jsonObject
        val schema = emittedRoute.getValue("schema").jsonObject
        val body = schema.getValue("body").jsonObject
        val file =
            body.getValue("properties").jsonObject
                .getValue("file").jsonObject

        assertEquals("object", body.getValue("type").jsonPrimitive.content)
        assertEquals("string", file.getValue("type").jsonPrimitive.content)
        assertEquals("binary", file.getValue("format").jsonPrimitive.content)
        assertEquals(
            listOf("file"),
            body.getValue("required").jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(
            listOf("multipart/form-data"),
            schema.getValue("consumes").jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(
            "multipart",
            emittedRoute.getValue("sdk").jsonObject
                .getValue("transport").jsonPrimitive.content,
        )
    }
}
