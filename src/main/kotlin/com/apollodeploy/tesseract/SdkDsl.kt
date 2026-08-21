package com.apollodeploy.tesseract

import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.routing.HttpMethodRouteSelector
import io.ktor.server.routing.OpenApiRoutePathFormat
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingHandler
import io.ktor.server.routing.RoutingNode
import io.ktor.server.routing.application
import io.ktor.server.routing.getAllRoutes
import io.ktor.server.routing.method
import io.ktor.server.routing.path
import io.ktor.server.routing.route
import io.ktor.util.AttributeKey
import java.util.LinkedHashMap
import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.reflect.typeOf

val SdkRouteConfigKey = AttributeKey<SdkRouteConfig>("TesseractSdkRouteConfig")

data class SdkRouteConfig(
    val operationId: String? = null,
    val methodName: String? = null,
    val summary: String? = null,
    val description: String? = null,
    val tags: List<String> = emptyList(),
    val internal: Boolean = false,
    val exclude: Boolean = false,
    val deprecated: Boolean = false,
    val deprecationMessage: String? = null,
    val transport: RequestTransport = RequestTransport.JSON,
    val timeoutMs: Int? = null,
    val prefix: String? = null,
    val requiredHeaders: List<RequiredHeaderSpec> = emptyList(),
    val returnType: String? = null,
    val sseReturnType: String? = null,
    val requestBodyType: KType? = null,
    val responses: List<ResponseSpec> = emptyList(),
    val pathParams: Map<String, ParameterSpec> = emptyMap(),
    val queryParams: Map<String, ParameterSpec> = emptyMap(),
    val headerParams: Map<String, ParameterSpec> = emptyMap(),
    val consumes: List<String> = emptyList(),
    val produces: List<String> = emptyList(),
    val sse: Boolean = false,
    val multipartFiles: Map<String, MultipartFileSpec> = emptyMap(),
)

class SdkRouteConfigBuilder {
    var operationId: String? = null
    var methodName: String? = null
    var summary: String? = null
    var description: String? = null
    val tags: MutableList<String> = mutableListOf()
    var internal: Boolean = false
    var exclude: Boolean = false
    var deprecated: Boolean = false
    var deprecationMessage: String? = null
    var transport: RequestTransport = RequestTransport.JSON
    var timeoutMs: Int? = null
    var prefix: String? = null
    var returnType: String? = null
    var sseReturnType: String? = null
    var sse: Boolean = false

    @PublishedApi
    internal var requestBodyType: KType? = null

    private val responses = LinkedHashMap<Int, KType?>()
    private val pathParams = linkedMapOf<String, ParameterSpec>()
    private val queryParams = linkedMapOf<String, ParameterSpec>()
    private val headerParams = linkedMapOf<String, ParameterSpec>()
    private val multipartFiles = linkedMapOf<String, MultipartFileSpec>()
    private val requiredHeaders = mutableListOf<RequiredHeaderSpec>()
    private val consumes = linkedSetOf<String>()
    private val produces = linkedSetOf<String>()

    fun tag(vararg values: String) {
        tags += values.filter(String::isNotBlank)
    }

    fun deprecated(message: String? = null) {
        deprecated = true
        deprecationMessage = message
    }

    /** Supports both named DTOs and generic bodies such as `List<CreateItemRequest>`. */
    @OptIn(ExperimentalStdlibApi::class)
    inline fun <reified T> requestBody(
        transport: RequestTransport = RequestTransport.JSON,
    ) {
        requestBodyType = typeOf<T>()
        this.transport = transport
    }

    fun multipartFile(
        name: String,
        required: Boolean = true,
        description: String? = null,
    ) {
        require(name.isNotBlank()) { "Multipart file name cannot be blank" }
        multipartFiles[name] = MultipartFileSpec(required, description)
        transport = RequestTransport.MULTIPART
    }

    /** Supports both named DTOs and generic responses such as `List<Invoice>`. */
    @OptIn(ExperimentalStdlibApi::class)
    inline fun <reified T> response(
        status: HttpStatusCode = HttpStatusCode.OK,
    ) {
        response<T>(status.requireSuccess())
    }

    @OptIn(ExperimentalStdlibApi::class)
    inline fun <reified T> response(status: Int) {
        require(status in 200..299) { "Response status must be a 2xx status, got $status" }
        addResponse(status, typeOf<T>())
    }

    fun emptyResponse(status: HttpStatusCode = HttpStatusCode.NoContent) {
        addResponse(status.requireSuccess(), null)
    }

    fun emptyResponse(status: Int) {
        require(status in 200..299) { "Response status must be a 2xx status, got $status" }
        addResponse(status, null)
    }

    @PublishedApi
    internal fun addResponse(
        status: Int,
        type: KType?,
    ) {
        responses[status] = type
    }

    fun pathParam(
        name: String,
        type: SchemaType = SchemaType.STRING,
        description: String? = null,
    ) {
        pathParams[name] = ParameterSpec(type = type, required = true, description = description)
    }

    inline fun <reified T : Any> pathParam(
        name: String,
        description: String? = null,
    ) = pathParam(name, schemaTypeOf<T>(), description)

    fun queryParam(
        name: String,
        type: SchemaType = SchemaType.STRING,
        required: Boolean = false,
        description: String? = null,
        deprecated: Boolean = false,
    ) {
        queryParams[name] = ParameterSpec(type, required, description, deprecated)
    }

    inline fun <reified T : Any> queryParam(
        name: String,
        required: Boolean = false,
        description: String? = null,
        deprecated: Boolean = false,
    ) = queryParam(name, schemaTypeOf<T>(), required, description, deprecated)

    fun headerParam(
        name: String,
        type: SchemaType = SchemaType.STRING,
        required: Boolean = false,
        description: String? = null,
    ) {
        headerParams[name] = ParameterSpec(type, required, description)
    }

    inline fun <reified T : Any> headerParam(
        name: String,
        required: Boolean = false,
        description: String? = null,
    ) = headerParam(name, schemaTypeOf<T>(), required, description)

    fun requiredHeader(
        name: String,
        paramName: String,
        description: String? = null,
    ) {
        require(name.isNotBlank()) { "Header name cannot be blank" }
        require(paramName.isNotBlank()) { "Header parameter name cannot be blank" }
        requiredHeaders += RequiredHeaderSpec(name, paramName, description)
    }

    fun consumes(vararg contentTypes: ContentType) {
        consumes += contentTypes.map(ContentType::toString)
    }

    fun consumes(vararg contentTypes: String) {
        consumes += contentTypes.filter(String::isNotBlank)
    }

    fun produces(vararg contentTypes: ContentType) {
        produces += contentTypes.map(ContentType::toString)
    }

    fun produces(vararg contentTypes: String) {
        produces += contentTypes.filter(String::isNotBlank)
    }

    fun build(): SdkRouteConfig {
        require(timeoutMs == null || timeoutMs!! > 0) { "timeoutMs must be greater than zero" }
        require(operationId?.isNotBlank() != false) { "operationId cannot be blank" }
        require(methodName?.isNotBlank() != false) { "methodName cannot be blank" }
        require(requestBodyType == null || multipartFiles.isEmpty()) {
            "A route cannot declare both a typed request body and multipart files"
        }

        return SdkRouteConfig(
            operationId = operationId,
            methodName = methodName,
            summary = summary,
            description = description,
            tags = tags.toList(),
            internal = internal,
            exclude = exclude,
            deprecated = deprecated,
            deprecationMessage = deprecationMessage,
            transport = transport,
            timeoutMs = timeoutMs,
            prefix = prefix,
            requiredHeaders = requiredHeaders.toList(),
            returnType = returnType,
            sseReturnType = sseReturnType,
            requestBodyType = requestBodyType,
            multipartFiles = multipartFiles.toMap(),
            responses = responses.map { ResponseSpec(it.key, it.value) },
            pathParams = pathParams.toMap(),
            queryParams = queryParams.toMap(),
            headerParams = headerParams.toMap(),
            consumes = consumes.toList(),
            produces = produces.toList(),
            sse = sse || transport == RequestTransport.STREAM,
        )
    }
}

@PublishedApi
internal inline fun <reified T : Any> schemaTypeOf(): SchemaType = schemaTypeOf(T::class)

@PublishedApi
internal fun schemaTypeOf(type: KClass<*>): SchemaType =
    when (type) {
        String::class, Char::class -> SchemaType.STRING
        Boolean::class -> SchemaType.BOOLEAN
        Byte::class, Short::class, Int::class, Long::class -> SchemaType.INTEGER
        Float::class, Double::class -> SchemaType.NUMBER
        else -> if (type.java.isEnum) {
            SchemaType.STRING
        } else {
            throw IllegalArgumentException("${type.qualifiedName} is not a supported route parameter type")
        }
    }

class SdkDomainBuilder internal constructor(
    private val route: Route,
    private val registration: DomainRegistration,
) {
    fun get(path: String = "/", sdk: SdkRouteConfigBuilder.() -> Unit = {}, body: RoutingHandler): Route =
        register(HttpMethod.Get, path, sdk, body)

    fun post(path: String = "/", sdk: SdkRouteConfigBuilder.() -> Unit = {}, body: RoutingHandler): Route =
        register(HttpMethod.Post, path, sdk, body)

    fun put(path: String = "/", sdk: SdkRouteConfigBuilder.() -> Unit = {}, body: RoutingHandler): Route =
        register(HttpMethod.Put, path, sdk, body)

    fun patch(path: String = "/", sdk: SdkRouteConfigBuilder.() -> Unit = {}, body: RoutingHandler): Route =
        register(HttpMethod.Patch, path, sdk, body)

    fun delete(path: String = "/", sdk: SdkRouteConfigBuilder.() -> Unit = {}, body: RoutingHandler): Route =
        register(HttpMethod.Delete, path, sdk, body)

    fun head(path: String = "/", sdk: SdkRouteConfigBuilder.() -> Unit = {}, body: RoutingHandler): Route =
        register(HttpMethod.Head, path, sdk, body)

    fun options(path: String = "/", sdk: SdkRouteConfigBuilder.() -> Unit = {}, body: RoutingHandler): Route =
        register(HttpMethod.Options, path, sdk, body)

    fun route(
        method: HttpMethod,
        path: String = "/",
        sdk: SdkRouteConfigBuilder.() -> Unit = {},
        body: RoutingHandler,
    ): Route = register(method, path, sdk, body)

    private fun register(
        method: HttpMethod,
        path: String,
        configure: SdkRouteConfigBuilder.() -> Unit,
        body: RoutingHandler,
    ): Route {
        val relativePath = normalizePath(path)
        val endpoint =
            if (relativePath == "/") {
                route.method(method) { handle(body) }
            } else {
                route.route(relativePath, method) { handle(body) }
            }
        val config = SdkRouteConfigBuilder().apply(configure).build()

        if (!config.exclude) {
            val fullPath = joinPaths(registration.prefix, relativePath)
            route.application.tesseractRegistry().register(
                RegisteredSdkRoute(
                    url = ktorPathToManifestPath(fullPath),
                    method = method.value.uppercase(),
                    pathParamNames = extractPathParamNames(fullPath),
                    config = config,
                ),
            )
            endpoint.attributes.put(SdkRouteConfigKey, config)
        }

        return endpoint
    }
}

/**
 * Preferred route API. The path and method are explicit, so the generator does not need
 * to reverse-engineer Ktor's route tree.
 */
fun Route.sdkDomain(
    prefix: String,
    domain: String? = null,
    fileName: String? = null,
    description: String? = null,
    stability: DomainStability = DomainStability.STABLE,
    routes: SdkDomainBuilder.() -> Unit,
): Route {
    val registration =
        DomainRegistration(
            prefix = normalizePath(prefix),
            domain = domain,
            fileName = fileName,
            description = description,
            stability = stability,
        )
    application.tesseractRegistry().register(registration)

    val domainRoute = if (registration.prefix == "/") this else route(registration.prefix) { }
    SdkDomainBuilder(domainRoute, registration).routes()
    return domainRoute
}

/** Compatibility API for existing Ktor routes. New code should prefer [sdkDomain]. */
fun Route.sdk(configure: SdkRouteConfigBuilder.() -> Unit = {}): Route =
    sdk(SdkRouteConfigBuilder().apply(configure).build())

fun Route.sdk(config: SdkRouteConfig): Route {
    if (config.exclude) return this

    val endpoint = findHttpEndpoint()
    val method = endpoint.httpMethod()
        ?: throw IllegalArgumentException("Could not determine the HTTP method for route ${endpoint.path}")
    val path = endpoint.path(OpenApiRoutePathFormat)

    application.tesseractRegistry().register(
        RegisteredSdkRoute(
            url = ktorPathToManifestPath(path),
            method = method.value.uppercase(),
            pathParamNames = extractPathParamNames(path),
            config = config,
        ),
    )
    endpoint.attributes.put(SdkRouteConfigKey, config)
    return this
}

@Deprecated("Register domains with Route.sdkDomain(...) or TesseractPluginConfig.domain(...)")
fun sdkDomain(
    prefix: String,
    domain: String,
    stability: DomainStability = DomainStability.STABLE,
) {
    LegacyDomainRegistry.register(
        DomainRegistration(
            prefix = normalizePath(prefix),
            domain = domain,
            stability = stability,
        ),
    )
}

@Deprecated("Use the DomainStability overload")
fun sdkDomain(
    prefix: String,
    domain: String,
    stability: String,
) {
    val parsed = DomainStability.entries.firstOrNull { it.value == stability.lowercase() }
        ?: throw IllegalArgumentException("Unsupported domain stability: $stability")
    sdkDomain(prefix, domain, parsed)
}

private fun Route.findHttpEndpoint(): RoutingNode {
    val node = this as? RoutingNode
        ?: throw IllegalArgumentException("Tesseract only supports Ktor RoutingNode routes")
    if (node.httpMethod() != null) return node

    val endpoints = node.getAllRoutes().filter { it.httpMethod() != null }
    require(endpoints.size == 1) {
        "Expected one HTTP endpoint below route ${node.path}, found ${endpoints.size}. " +
            "Call .sdk { } on the concrete route."
    }
    return endpoints.single()
}

private fun RoutingNode.httpMethod(): HttpMethod? {
    var node: RoutingNode? = this
    while (node != null) {
        val selector = node.selector
        if (selector is HttpMethodRouteSelector) return selector.method
        node = node.parent
    }
    return null
}

internal fun normalizePath(value: String): String {
    val path = value.trim()
    if (path.isEmpty() || path == "/") return "/"
    return "/${path.trim('/')}"
}

internal fun joinPaths(
    prefix: String,
    path: String,
): String {
    val left = normalizePath(prefix).removeSuffix("/")
    val right = normalizePath(path)
    return when {
        left.isEmpty() -> right
        right == "/" -> left.ifEmpty { "/" }
        else -> "$left$right"
    }
}

private val ktorPathParameter = Regex("""\{([^}?]+)\??}""")
private val manifestPathParameter = Regex(""":([A-Za-z_][A-Za-z0-9_]*)""")

internal fun ktorPathToManifestPath(path: String): String =
    normalizePath(path).replace(ktorPathParameter) { ":${it.groupValues[1]}" }

internal fun extractPathParamNames(path: String): List<String> =
    buildList {
        ktorPathParameter.findAll(path).forEach { add(it.groupValues[1]) }
        manifestPathParameter.findAll(path).forEach { add(it.groupValues[1]) }
    }.distinct()
