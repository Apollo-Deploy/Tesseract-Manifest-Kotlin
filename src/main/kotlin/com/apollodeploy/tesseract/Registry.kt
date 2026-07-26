package com.apollodeploy.tesseract

import io.ktor.server.application.Application
import io.ktor.util.AttributeKey

internal data class RegisteredSdkRoute(
    val url: String,
    val method: String,
    val pathParamNames: List<String>,
    val config: SdkRouteConfig,
)

internal class TesseractRegistry {
    private val routes = linkedMapOf<String, RegisteredSdkRoute>()
    private val domains = linkedMapOf<String, DomainRegistration>()

    @Synchronized
    fun register(route: RegisteredSdkRoute) {
        routes["${route.method} ${route.url}"] = route
    }

    @Synchronized
    fun register(domain: DomainRegistration) {
        domains[normalizePath(domain.prefix)] = domain.copy(prefix = normalizePath(domain.prefix))
    }

    @Synchronized
    fun routes(): List<RegisteredSdkRoute> = routes.values.toList()

    @Synchronized
    fun domains(): List<DomainRegistration> = domains.values.toList()
}

private val TesseractRegistryKey = AttributeKey<TesseractRegistry>("TesseractManifestRegistry")

internal fun Application.tesseractRegistry(): TesseractRegistry =
    attributes.computeIfAbsent(TesseractRegistryKey, ::TesseractRegistry)

/** Compatibility storage for the old standalone sdkDomain(...) helper. */
internal object LegacyDomainRegistry {
    private val domains = linkedMapOf<String, DomainRegistration>()

    @Synchronized
    fun register(domain: DomainRegistration) {
        domains[normalizePath(domain.prefix)] = domain.copy(prefix = normalizePath(domain.prefix))
    }

    @Synchronized
    fun snapshot(): List<DomainRegistration> = domains.values.toList()
}
