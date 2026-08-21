package com.apollodeploy.tesseract

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object ManifestBuilder {
    fun build(
        routes: List<RegisteredSdkRoute>,
        info: ManifestInfo,
        domains: List<DomainRegistration> = emptyList(),
        schemaPackage: SchemaPackageConfig? = null,
    ): JsonObject {
        require(info.title.isNotBlank()) { "Manifest title cannot be blank" }
        require(info.version.isNotBlank()) { "Manifest version cannot be blank" }
        require(schemaPackage?.name?.isNotBlank() != false) { "Schema package name cannot be blank" }

        val typeNameResolver = SchemaExtractor()
        val externalTypeNames = schemaPackage?.types
            ?.mapTo(linkedSetOf()) { typeNameResolver.typeNameFor(it) }
            .orEmpty()
        val extractor = SchemaExtractor(externalTypeNames)
        val groups = groupByDomain(routes, domains)

        val manifestDomains = buildJsonArray {
            groups.forEach { add(buildDomain(it, extractor)) }
        }
        val definitions = extractor.definitions()

        return buildJsonObject {
            put("\$schema", "sdk-manifold/v1")
            put(
                "info",
                buildJsonObject {
                    put("title", info.title)
                    put("version", info.version)
                    put("versionBump", info.versionBump.value)
                    info.description?.takeIf(String::isNotBlank)?.let { put("description", it) }
                    info.baseUrl?.takeIf(String::isNotBlank)?.let { put("baseUrl", it) }
                },
            )
            put("domains", manifestDomains)
            if (definitions.isNotEmpty()) put("definitions", JsonObject(definitions))
            schemaPackage?.let { packageConfig ->
                put(
                    "schemaPackage",
                    buildJsonObject {
                        put("name", packageConfig.name)
                        packageConfig.version?.takeIf(String::isNotBlank)?.let { put("version", it) }
                        packageConfig.importPath?.takeIf(String::isNotBlank)?.let { put("importPath", it) }
                    },
                )
            }
        }
    }

    private data class DomainGroup(
        val registration: DomainRegistration,
        val routes: List<RegisteredSdkRoute>,
    )

    private fun groupByDomain(
        routes: List<RegisteredSdkRoute>,
        registrations: List<DomainRegistration>,
    ): List<DomainGroup> {
        val normalizedRegistrations = registrations
            .map { it.copy(prefix = normalizePath(it.prefix)) }
            .distinctBy { it.prefix }
            .sortedByDescending { it.prefix.length }
        val grouped = linkedMapOf<String, Pair<DomainRegistration, MutableList<RegisteredSdkRoute>>>()

        routes.forEach { route ->
            val registration = normalizedRegistrations.firstOrNull { matchesPrefix(route.url, it.prefix) }
                ?: DomainRegistration(prefix = derivePrefix(route.url))
            grouped.getOrPut(registration.prefix) { registration to mutableListOf() }.second += route
        }

        return grouped.values.map { (registration, groupedRoutes) ->
            DomainGroup(registration, groupedRoutes)
        }
    }

    private fun matchesPrefix(
        path: String,
        prefix: String,
    ): Boolean = prefix == "/" || path == prefix || path.startsWith("$prefix/")

    private fun derivePrefix(url: String): String {
        val first = url.split('/').firstOrNull { it.isNotBlank() && !it.startsWith(':') }
        return first?.let { "/$it" } ?: "/"
    }

    private fun buildDomain(
        group: DomainGroup,
        extractor: SchemaExtractor,
    ): JsonObject =
        buildJsonObject {
            val registration = group.registration
            put("prefix", registration.prefix)
            registration.domain?.takeIf(String::isNotBlank)?.let { put("domain", it) }
            registration.fileName?.takeIf(String::isNotBlank)?.let { put("fileName", it) }
            registration.description?.takeIf(String::isNotBlank)?.let { put("description", it) }
            if (registration.stability != DomainStability.STABLE) {
                put("stability", registration.stability.value)
            }
            put(
                "routes",
                buildJsonArray {
                    group.routes.forEach { route ->
                        add(buildRoute(registration.prefix, route, extractor))
                    }
                },
            )
        }

    private fun buildRoute(
        domainPrefix: String,
        route: RegisteredSdkRoute,
        extractor: SchemaExtractor,
    ): JsonObject =
        buildJsonObject {
            put("method", route.method)
            put("url", relativePath(domainPrefix, route.url))

            val schema = buildRouteSchema(route, extractor)
            if (schema.isNotEmpty()) put("schema", schema)

            val sdk = buildSdkBlock(route.config)
            if (sdk.isNotEmpty()) put("sdk", sdk)
            if (route.config.sse) put("sse", true)
        }

    private fun relativePath(
        prefix: String,
        path: String,
    ): String {
        if (prefix == "/") return normalizePath(path)
        return normalizePath(path.removePrefix(prefix))
    }

    private fun buildRouteSchema(
        route: RegisteredSdkRoute,
        extractor: SchemaExtractor,
    ): JsonObject =
        buildJsonObject {
            val config = route.config
            config.operationId?.let { put("operationId", it) }
            config.summary?.let { put("summary", it) }
            config.description?.let { put("description", it) }
            if (config.tags.isNotEmpty()) put("tags", JsonArray(config.tags.map(::JsonPrimitive)))

            val pathParams = linkedMapOf<String, ParameterSpec>()
            route.pathParamNames.forEach { name ->
                pathParams[name] = config.pathParams[name] ?: ParameterSpec(required = true)
            }
            if (pathParams.isNotEmpty()) put("params", parameterObject(pathParams, forceRequired = true))
            if (config.queryParams.isNotEmpty()) put("querystring", parameterObject(config.queryParams))
            if (config.headerParams.isNotEmpty()) put("headers", parameterObject(config.headerParams))

            when {
                config.multipartFiles.isNotEmpty() -> put("body", multipartBody(config.multipartFiles))
                config.requestBodyType != null -> put("body", extractor.schemaFor(config.requestBodyType))
            }

            if (config.responses.isNotEmpty()) {
                put(
                    "response",
                    buildJsonObject {
                        config.responses.forEach { response ->
                            put(
                                response.status.toString(),
                                response.type?.let(extractor::schemaFor)
                                    ?: buildJsonObject { put("type", "null") },
                            )
                        }
                    },
                )
            }

            val contentTypes = config.consumes.ifEmpty {
                if (config.requestBodyType != null || config.multipartFiles.isNotEmpty()) {
                    config.transport.contentType?.let(::listOf).orEmpty()
                } else {
                    emptyList()
                }
            }
            if (contentTypes.isNotEmpty()) {
                put("consumes", JsonArray(contentTypes.map(::JsonPrimitive)))
            }
            if (config.produces.isNotEmpty()) {
                put("produces", JsonArray(config.produces.map(::JsonPrimitive)))
            }
        }

    private fun multipartBody(files: Map<String, MultipartFileSpec>): JsonObject =
        buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    files.forEach { (name, spec) ->
                        put(
                            name,
                            buildJsonObject {
                                put("type", "string")
                                put("format", "binary")
                                spec.description?.takeIf(String::isNotBlank)?.let {
                                    put("description", it)
                                }
                            },
                        )
                    }
                },
            )
            val required = files.filterValues(MultipartFileSpec::required).keys
            if (required.isNotEmpty()) put("required", JsonArray(required.map(::JsonPrimitive)))
        }

    private fun parameterObject(
        parameters: Map<String, ParameterSpec>,
        forceRequired: Boolean = false,
    ): JsonObject =
        buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    parameters.forEach { (name, spec) ->
                        put(
                            name,
                            buildJsonObject {
                                put("type", spec.type.value)
                                spec.description?.let { put("description", it) }
                                if (spec.deprecated) put("deprecated", true)
                            },
                        )
                    }
                },
            )

            val required = parameters.filterValues { forceRequired || it.required }.keys
            if (required.isNotEmpty()) put("required", JsonArray(required.map(::JsonPrimitive)))
        }

    private fun buildSdkBlock(config: SdkRouteConfig): JsonObject =
        buildJsonObject {
            config.operationId?.let { put("operationId", it) }
            config.methodName?.let { put("methodName", it) }
            config.description?.let { put("description", it) }
            if (config.internal) put("internal", true)
            if (config.transport != RequestTransport.JSON) put("transport", config.transport.value)
            if (config.deprecated) {
                put(
                    "deprecated",
                    config.deprecationMessage?.let(::JsonPrimitive) ?: JsonPrimitive(true),
                )
            }
            config.timeoutMs?.let { put("timeout", it) }
            config.prefix?.let { put("prefix", normalizePath(it)) }
            config.returnType?.let { put("returnType", it) }
            config.sseReturnType?.let { put("sseReturnType", it) }
            if (config.requiredHeaders.isNotEmpty()) {
                put(
                    "requiredHeaders",
                    buildJsonArray {
                        config.requiredHeaders.forEach { header ->
                            add(
                                buildJsonObject {
                                    put("name", header.name)
                                    put("paramName", header.paramName)
                                    header.description?.let { put("description", it) }
                                },
                            )
                        }
                    },
                )
            }
        }
}
