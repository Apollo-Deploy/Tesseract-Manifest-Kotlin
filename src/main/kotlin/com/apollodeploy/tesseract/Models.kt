package com.apollodeploy.tesseract

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import kotlin.reflect.KType

/** Version increment used when Tesseract resolves the next package version. */
enum class VersionBump(val value: String) {
    PATCH("patch"),
    MINOR("minor"),
    MAJOR("major"),
}

/** SDK language supported by Tesseract. */
enum class TargetLanguage(val value: String) {
    TYPESCRIPT("typescript"),
    KOTLIN("kotlin"),
    PYTHON("python"),
    GO("go"),
    RUST("rust"),
    CSHARP("csharp"),
    RUBY("ruby"),
    PHP("php"),
}

enum class SdkStyle(val value: String) {
    FUNCTIONAL("functional"),
    CLASS("class"),
}

enum class ClientType(val value: String) {
    INTERNAL("internal"),
    PUBLIC("public"),
}

enum class DomainStability(val value: String) {
    STABLE("stable"),
    EXPERIMENTAL("experimental"),
    INTERNAL("internal"),
}

enum class RequestTransport(
    val value: String,
    val contentType: String?,
) {
    JSON("json", ContentType.Application.Json.toString()),
    MULTIPART("multipart", ContentType.MultiPart.FormData.toString()),
    BINARY("binary", ContentType.Application.OctetStream.toString()),
    STREAM("stream", null),
}

/** JSON Schema primitive used for path, query, and header parameters. */
enum class SchemaType(val value: String) {
    STRING("string"),
    INTEGER("integer"),
    NUMBER("number"),
    BOOLEAN("boolean"),
}

data class ManifestInfo(
    val title: String,
    val version: String,
    val versionBump: VersionBump = VersionBump.PATCH,
    val description: String? = null,
    val baseUrl: String? = null,
)

/**
 * A TypeScript schema package that owns types referenced by the manifest.
 *
 * Keep this null when generating models locally. When it is set, every route-reachable
 * model should be exported by the configured package because sdk-manifold/v1 currently
 * has one package-level ownership declaration rather than per-model ownership.
 */
data class SchemaPackageConfig(
    val name: String,
    val version: String? = null,
    val importPath: String? = null,
    val types: Set<KType> = emptySet(),
)

data class DomainRegistration(
    val prefix: String,
    val domain: String? = null,
    val fileName: String? = null,
    val description: String? = null,
    val stability: DomainStability = DomainStability.STABLE,
)

data class ParameterSpec(
    val type: SchemaType = SchemaType.STRING,
    val required: Boolean = false,
    val description: String? = null,
    val deprecated: Boolean = false,
)

data class MultipartFileSpec(
    val required: Boolean = true,
    val description: String? = null,
)

data class RequiredHeaderSpec(
    val name: String,
    val paramName: String,
    val description: String? = null,
)

data class ResponseSpec(
    val status: Int,
    val type: KType?,
)

@PublishedApi
internal fun HttpStatusCode.requireSuccess(): Int {
    require(value in 200..299) { "Response status must be a 2xx status, got $value" }
    return value
}
