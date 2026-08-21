# Tesseract Ktor Manifest

A small Ktor integration that exports `sdk-manifold/v1` manifests for Apollo Deploy Tesseract.

The library keeps route registration explicit, derives schemas from `kotlinx.serialization`, and can either write a manifest or run the Tesseract CLI.

## What changed from the original implementation

- Uses application-scoped route and domain registries instead of process-global route state.
- Provides an explicit `sdkDomain { get/post/... }` DSL that does not parse `Route.toString()`.
- Keeps the existing `.sdk { }` extension as a compatibility path.
- Uses `KType` rather than `KClass`, preserving generic bodies and responses such as `List<Invoice>`.
- Fails with the concrete model name when a serializer is missing instead of silently omitting the schema.
- Treats nullable fields without defaults as required and nullable.
- Emits value classes as scalar aliases.
- Preserves `integer`, enum, list, map, sealed-class, UUID, date, and date-time schemas.
- Supports multiple successful response statuses.
- Supports Tesseract's current route metadata: transport, timeout, deprecation, required headers, return overrides, SSE return types, and domain documentation.
- Adds `versionBump` to manifest metadata.
- Writes the manifest without terminating the JVM. CLI failures become normal exceptions.
- Automatically omits TypeScript `schemaPackage` ownership for non-TypeScript targets so those targets generate models locally.

## Installation

```kotlin
repositories {
    mavenCentral()
}

dependencies {
    implementation("com.apollodeploy:tesseract-ktor-manifest:1.2.0")
}
```

The consuming application must use `kotlinx.serialization` for request and response DTOs.

## Route setup

Prefer the explicit domain DSL:

```kotlin
@Serializable
data class ActiveSubscription(
    val id: String,
    val status: String,
    val renewsAt: Instant?,
)

fun Route.billingRoutes(service: BillingService) {
    sdkDomain(
        prefix = "/billing",
        domain = "billing",
        description = "Subscriptions, invoices, and payment methods",
    ) {
        get(
            path = "/subscriptions",
            sdk = {
                operationId = "getActiveSubscriptions"
                summary = "Get active subscriptions"
                response<List<ActiveSubscription>>()
                produces(ContentType.Application.Json)
            },
        ) {
            call.respond(service.getActiveSubscriptions())
        }
    }
}
```

Generic responses are preserved. The example above produces an array response whose items reference the `ActiveSubscription` definition rather than degrading to `unknown`.

Existing routes can still append `.sdk { }`:

```kotlin
get("/billing/subscriptions") {
    call.respond(service.getActiveSubscriptions())
}.sdk {
    operationId = "getActiveSubscriptions"
    response<List<ActiveSubscription>>()
}
```

## Plugin setup

```kotlin
install(Tesseract) {
    info = ManifestInfo(
        title = "Apollo Billing API",
        version = "0.0.9",
        versionBump = VersionBump.PATCH,
        description = "Apollo Deploy billing services",
        baseUrl = "https://billing.apollodeploy.com",
    )

    output = Path.of("sdk/typescript")
    packageName = "@apollo-deploy/billing-sdk"
    language = TargetLanguage.TYPESCRIPT
    clientType = ClientType.INTERNAL

    // Use Bun when Tesseract is linked into the repository.
    command = listOf("bunx", "tesseract")
}
```

Run generation:

```bash
TESSERACT_GENERATE=1 ./gradlew run
```

Export only the manifest:

```bash
TESSERACT_MANIFEST_PATH=build/tesseract/billing-manifest.json ./gradlew run
```

Or configure it directly:

```kotlin
install(Tesseract) {
    enabled = true
    runGenerator = false
    manifestOutput = Path.of("build/tesseract/billing-manifest.json")
}
```

## Avoid starting Redis and other infrastructure

Manifest generation still starts the Ktor application so routes can register. Skip unrelated infrastructure while generation is active:

```kotlin
if (!isTesseractGeneration) {
    installRedis()
    installMetrics()
    startBackgroundWorkers()
}
```

Keep route registration active. Only skip services that are not required to construct the routes.

## Billing responses and `unknown`

Every SDK-visible route must declare its concrete runtime response:

```kotlin
sdk = {
    response<BillingPortalResponse>()
}
```

Do not omit `response<T>()`, and do not use an untyped placeholder. Tesseract can only generate what the manifest describes.

All response DTOs must be serializable:

```kotlin
@Serializable
data class BillingPortalResponse(
    val portalUrl: String,
)
```

A missing serializer now fails generation with the model name instead of quietly producing an incomplete manifest.

### Platform API proxy boundary

A generated TypeScript interface is not a runtime schema. If the TypeScript Platform API proxies the Kotlin Billing API, it must consume the Billing manifest definitions or another generated runtime schema artifact for its Fastify `schema.response` blocks. Leaving the Platform route as `z.unknown()` will still generate `Promise<unknown>` even when the upstream Billing manifest is correct.

Publish or copy the generated Billing manifest alongside the Billing SDK, then use its operation response schemas when defining the Platform proxy routes. The manifest is the language-neutral contract; TypeScript declarations alone are not.

## External schema packages

```kotlin
install(Tesseract) {
    schemaPackage(
        name = "@apollo-deploy/schemas",
        version = "^1.7.0",
    ) {
        type<ActiveSubscription>()
        type<BillingPortalResponse>()
    }
}
```

`schemaPackage` applies to TypeScript output. It is automatically omitted for Kotlin, Go, Python, Rust, C#, Ruby, and PHP so those SDKs generate local models.

The current manifest format has one package-level schema owner. Use this only when the configured package exports all route-reachable models. Mixed ownership should remain local until the manifest format supports per-model package ownership.

## Additional route metadata

```kotlin
post(
    path = "/checkout",
    sdk = {
        operationId = "createCheckout"
        summary = "Create checkout session"
        description = "Creates a short-lived checkout URL."
        requestBody<CreateCheckoutRequest>()
        response<CreateCheckoutResponse>(HttpStatusCode.Created)
        requiredHeader("X-Organization-Id", "organizationId")
        timeoutMs = 15_000
        transport = RequestTransport.JSON
    },
) {
    // handler
}
```

Multipart file uploads declare each binary field directly:

```kotlin
sdk = {
    operationId = "importDmarcReports"
    multipartFile("file")
    response<DmarcImportResponse>()
}
```

This emits a required `file` property with JSON Schema format `binary`, sets the request content
type to `multipart/form-data`, and marks the SDK transport as multipart.

Multiple successful responses are supported:

```kotlin
sdk = {
    response<Invoice>(HttpStatusCode.OK)
    emptyResponse(HttpStatusCode.NoContent)
}
```

SSE:

```kotlin
sdk = {
    operationId = "streamUsage"
    transport = RequestTransport.STREAM
    response<UsageEvent>()
    sseReturnType = "UsageEvent"
}
```

## Programmatic manifest API

```kotlin
val manifest: JsonObject = TesseractManifest.build(
    application = application,
    info = ManifestInfo("Apollo Billing API", "1.0.0"),
)

TesseractManifest.write(
    application = application,
    path = Path.of("build/tesseract/manifest.json"),
    info = ManifestInfo("Apollo Billing API", "1.0.0"),
)
```

### Arbitrary JSON values

`kotlinx.serialization.json.JsonElement`, `JsonObject`, `JsonArray`, `JsonPrimitive`, and `JsonNull` are emitted as JSON transport schemas rather than generated API models. For TypeScript, a `JsonElement` property becomes a JSON-safe union such as `null | boolean | number | string | unknown[] | Record<string, unknown>` instead of references to kotlinx.serialization internals.
