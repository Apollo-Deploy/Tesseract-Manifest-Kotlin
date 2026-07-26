package com.apollodeploy.tesseract

import kotlin.test.Test
import kotlin.test.assertEquals

class PathUtilsTest {
    @Test
    fun `normalizes and joins paths`() {
        assertEquals("/users", normalizePath("users/"))
        assertEquals("/v1/users", joinPaths("/v1", "users"))
        assertEquals("/v1", joinPaths("/v1", "/"))
    }

    @Test
    fun `converts Ktor parameters to manifest parameters`() {
        assertEquals("/users/:userId", ktorPathToManifestPath("/users/{userId}"))
        assertEquals(listOf("userId", "projectId"), extractPathParamNames("/users/{userId}/:projectId"))
    }
}
