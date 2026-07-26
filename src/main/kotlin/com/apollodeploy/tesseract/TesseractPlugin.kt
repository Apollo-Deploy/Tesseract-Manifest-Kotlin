package com.apollodeploy.tesseract

import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStarted
import io.ktor.server.application.ServerReady
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.hooks.MonitoringEvent
import io.ktor.server.application.log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.nio.file.Path
import kotlin.io.path.absolute
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.reflect.KType
import kotlin.reflect.typeOf

class SchemaPackageBuilder internal constructor(
    private val name: String,
    private val version: String?,
    private val importPath: String?,
) {
    private val types = linkedSetOf<KType>()

    @OptIn(ExperimentalStdlibApi::class)
    inline fun <reified T> type() {
        add(typeOf<T>())
    }

    @PublishedApi
    internal fun add(type: KType) {
        types += type
    }

    internal fun build(): SchemaPackageConfig =
        SchemaPackageConfig(
            name = name,
            version = version,
            importPath = importPath,
            types = types.toSet(),
        )
}

class TesseractPluginConfig {
    var info: ManifestInfo = ManifestInfo(title = "API", version = "0.1.0")
    var output: Path = Path.of("sdk")
    var packageName: String? = null
    var packageVersion: String? = null
    var clientName: String? = null
    var baseUrl: String? = null
    var language: TargetLanguage = TargetLanguage.TYPESCRIPT
    var sdkStyle: SdkStyle = SdkStyle.FUNCTIONAL
    var clientType: ClientType = ClientType.INTERNAL
    var schemaPackage: SchemaPackageConfig? = null

    /** Write the generated sdk-manifold/v1 manifest here. */
    var manifestOutput: Path =
        System.getenv("TESSERACT_MANIFEST_PATH")?.let(Path::of)
            ?: Path.of("build", "tesseract", "manifest.json")

    /** Run the Tesseract CLI after exporting the manifest. */
    var runGenerator: Boolean = System.getenv("TESSERACT_MANIFEST_PATH") == null

    /** Generate only when explicitly enabled, keeping normal application startup untouched. */
    var enabled: Boolean =
        environmentFlag("TESSERACT_GENERATE") || System.getenv("TESSERACT_MANIFEST_PATH") != null

    /** Stop the Ktor engine once generation finishes. */
    var stopAfterGeneration: Boolean = true

    /** Command prefix used before `generate`, e.g. `listOf("bunx", "tesseract")`. */
    var command: List<String> = listOf("npx", "tesseract")
    var workingDirectory: Path? = null
    var dryRun: Boolean = false
    var check: Boolean = false
    var npmToken: String? = null
    var failOnError: Boolean = true

    internal val domains = mutableListOf<DomainRegistration>()

    fun domain(
        prefix: String,
        domain: String? = null,
        fileName: String? = null,
        description: String? = null,
        stability: DomainStability = DomainStability.STABLE,
    ) {
        domains +=
            DomainRegistration(
                prefix = normalizePath(prefix),
                domain = domain,
                fileName = fileName,
                description = description,
                stability = stability,
            )
    }

    /**
     * Configures a TypeScript schema package. The package is omitted automatically for
     * non-TypeScript targets so those SDKs generate their models locally.
     */
    fun schemaPackage(
        name: String,
        version: String? = null,
        importPath: String? = null,
        configure: SchemaPackageBuilder.() -> Unit = {},
    ) {
        schemaPackage = SchemaPackageBuilder(name, version, importPath).apply(configure).build()
    }
}

data class TesseractGenerationResult(
    val manifestPath: Path,
    val command: List<String>?,
    val exitCode: Int,
    val output: String,
)

class TesseractGenerationException(
    message: String,
    val result: TesseractGenerationResult,
) : IllegalStateException(message)

object TesseractManifest {
    fun build(
        application: Application,
        info: ManifestInfo,
        domains: List<DomainRegistration> = emptyList(),
        schemaPackage: SchemaPackageConfig? = null,
    ): JsonObject {
        val registry = application.tesseractRegistry()
        val routes = registry.routes()
        require(routes.isNotEmpty()) {
            "No SDK routes were registered. Use sdkDomain { ... } or append .sdk { ... } to Ktor routes."
        }

        val mergedDomains = linkedMapOf<String, DomainRegistration>()
        (LegacyDomainRegistry.snapshot() + domains + registry.domains()).forEach {
            val prefix = normalizePath(it.prefix)
            mergedDomains[prefix] = it.copy(prefix = prefix)
        }

        return ManifestBuilder.build(
            routes = routes,
            info = info,
            domains = mergedDomains.values.toList(),
            schemaPackage = schemaPackage,
        )
    }

    fun write(
        application: Application,
        path: Path,
        info: ManifestInfo,
        domains: List<DomainRegistration> = emptyList(),
        schemaPackage: SchemaPackageConfig? = null,
    ): Path {
        path.parent?.createDirectories()
        val manifest = build(application, info, domains, schemaPackage)
        path.writeText(manifestJson.encodeToString(JsonObject.serializer(), manifest))
        return path
    }
}

val Tesseract =
    createApplicationPlugin(
        name = "Tesseract",
        createConfiguration = ::TesseractPluginConfig,
    ) {
        val config = pluginConfig

        on(MonitoringEvent(ApplicationStarted)) { application ->
            if (!config.enabled) return@on

            // Export on ApplicationStarted (routes are registered), but do not stop the
            // engine here. In Ktor 3, ApplicationStarted fires before Netty bind;
            // stopping then races with engine.start() and fails with
            // RejectedExecutionException. ServerReady fires after bind succeeds.
            val result = runTesseract(application, config)
            if (result.output.isNotBlank()) {
                if (result.exitCode == 0) {
                    application.log.info("Tesseract:\n{}", result.output.trimEnd())
                } else {
                    application.log.error("Tesseract:\n{}", result.output.trimEnd())
                }
            }
            application.log.info("Tesseract manifest: {}", result.manifestPath.absolute())

            if (config.stopAfterGeneration) {
                application.monitor.subscribe(ServerReady) {
                    application.engine.stop(gracePeriodMillis = 0, timeoutMillis = 1_000)
                }
            }
        }
    }

/** Compatibility alias for the original plugin name. */
val TesseractPlugin = Tesseract

fun runTesseract(
    application: Application,
    config: TesseractPluginConfig,
): TesseractGenerationResult {
    require(config.command.isNotEmpty()) { "Tesseract command cannot be empty" }

    val manifestSchemaPackage =
        config.schemaPackage.takeIf { config.language == TargetLanguage.TYPESCRIPT }

    val manifestPath = TesseractManifest.write(
        application = application,
        path = config.manifestOutput,
        info = config.info,
        domains = config.domains,
        schemaPackage = manifestSchemaPackage,
    )

    if (!config.runGenerator) {
        return TesseractGenerationResult(manifestPath, null, 0, "Manifest exported")
    }

    val args = buildList {
        addAll(config.command)
        add("generate")
        add("--input")
        add(manifestPath.toString())
        add("--output")
        add(config.output.toString())
        add("--language")
        add(config.language.value)
        config.packageName?.takeIf(String::isNotBlank)?.let {
            add("--name")
            add(it)
        }
        config.packageVersion?.takeIf(String::isNotBlank)?.let {
            add("--package-version")
            add(it)
        }
        config.clientName?.takeIf(String::isNotBlank)?.let {
            add("--client-name")
            add(it)
        }
        config.baseUrl?.takeIf(String::isNotBlank)?.let {
            add("--base-url")
            add(it)
        }
        add("--sdk-style")
        add(config.sdkStyle.value)
        add("--client-type")
        add(config.clientType.value)
        if (config.dryRun) add("--dry-run")
        if (config.check) add("--check")
    }

    val processBuilder = ProcessBuilder(args).redirectErrorStream(true)
    config.workingDirectory?.let { processBuilder.directory(it.toFile()) }
    config.npmToken?.takeIf(String::isNotBlank)?.let {
        processBuilder.environment()["NPM_TOKEN"] = it
    }

    val process = processBuilder.start()
    val output = process.inputStream.bufferedReader().use { it.readText() }
    val exitCode = process.waitFor()
    val result = TesseractGenerationResult(manifestPath, args, exitCode, output)

    if (exitCode != 0 && config.failOnError) {
        throw TesseractGenerationException("Tesseract exited with code $exitCode", result)
    }
    return result
}

/** True while the current process was started for SDK/manifest generation. */
val isTesseractGeneration: Boolean
    get() =
        environmentFlag("TESSERACT_GENERATE") ||
            System.getenv("TESSERACT_MANIFEST_PATH") != null

private fun environmentFlag(name: String): Boolean =
    System.getenv(name)?.trim()?.lowercase() in setOf("1", "true", "yes", "on")

private val manifestJson =
    Json {
        prettyPrint = true
        prettyPrintIndent = "  "
        encodeDefaults = false
    }
