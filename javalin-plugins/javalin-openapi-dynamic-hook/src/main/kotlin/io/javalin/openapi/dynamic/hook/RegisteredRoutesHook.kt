package io.javalin.openapi.dynamic.hook

import io.javalin.openapi.HttpMethod
import io.javalin.openapi.OpenApiPluginRouteHandler
import io.javalin.openapi.dynamic.ReflectionSchemaContext
import io.javalin.openapi.formatOpenApiPath
import io.javalin.openapi.plugin.OpenApiHook
import io.javalin.openapi.plugin.OpenApiHookContext
import io.javalin.router.Endpoint
import java.util.function.Consumer

class RegisteredRoutesHookConfiguration {
    private var ignoreDefaultRoutes = true
    private val ignoredPathPrefixes = linkedSetOf<String>()

    fun clearDefaultIgnoredRoutes(): RegisteredRoutesHookConfiguration = apply {
        this.ignoreDefaultRoutes = false
    }

    fun withIgnoredPathPrefix(prefix: String): RegisteredRoutesHookConfiguration =
        withIgnoredPathPrefixes(prefix)

    fun withIgnoredPathPrefixes(vararg prefixes: String): RegisteredRoutesHookConfiguration = apply {
        prefixes.forEach { prefix ->
            ignoredPathPrefixes.add(normalizePathPrefix(prefix))
        }
    }

    internal fun ignores(endpoint: Endpoint, normalize: (String) -> String): Boolean =
        (ignoreDefaultRoutes && endpoint.handler is OpenApiPluginRouteHandler) ||
            ignoredPathPrefixes.any { normalize(endpoint.path).matchesPathPrefix(normalize(it)) }

    private fun normalizePathPrefix(prefix: String): String {
        val normalized = prefix.removeSuffix("/*").trimEnd('/').ifEmpty { "/" }
        require(normalized.startsWith('/')) { "Ignored path prefixes must start with '/': $prefix" }
        require('*' !in normalized) { "Ignored path prefixes only support a trailing /*: $prefix" }
        return normalized
    }

    private fun String.matchesPathPrefix(prefix: String): Boolean =
        prefix == "/" || this == prefix || startsWith("$prefix/")
}

class RegisteredRoutesHook @JvmOverloads constructor(
    userConfig: Consumer<RegisteredRoutesHookConfiguration> = Consumer {},
) : OpenApiHook {
    private val config = RegisteredRoutesHookConfiguration().also(userConfig::accept)

    override fun apply(context: OpenApiHookContext) {
        val schemaContext = ReflectionSchemaContext()
        context.builder.openApiVersion("3.1.0").ensureInfo()

        val router = context.state.router
        fun normalize(path: String): String {
            var result = formatOpenApiPath(path)
            if (router.treatMultipleSlashesAsSingleSlash) result = result.replace(Regex("/+"), "/")
            if (router.ignoreTrailingSlashes) result = result.trimEnd('/').ifEmpty { "/" }
            if (router.caseInsensitiveRoutes) result = result.lowercase()
            return result
        }

        fun key(path: String): String =
            normalize(path).replace(PATH_PARAM, "{}")

        val paths = context.builder.pathNames().groupByTo(mutableMapOf(), ::key)
        val declared = context.builder.declaredOperations.mapTo(mutableSetOf()) { operation ->
            operation.substringBefore(' ') + " " + key(operation.substringAfter(' '))
        }

        for (handler in context.state.internalRouter.allHttpHandlers()) {
            val endpoint = handler.endpoint
            if (HttpMethod.entries.none { it.name == endpoint.method.name() } || config.ignores(endpoint, ::normalize)) {
                continue
            }

            val template = key(endpoint.path)
            val method = endpoint.method.name().lowercase()
            val metadata = endpoint.metadata(OpenApiMetadata::class.java)
            val candidates = paths[template].orEmpty()
            val documented = candidates.firstOrNull { context.builder.hasOperation(it, method) }
            val registeredPath = formatOpenApiPath(endpoint.path)
            val path = when {
                documented != null -> documented
                candidates.isEmpty() || registeredPath in candidates -> registeredPath
                else -> candidates.last()
            }

            when {
                documented != null && metadata == null -> continue
                documented == null && "$method $template" in declared -> continue
            }

            if (candidates.isEmpty()) paths[template] = mutableListOf(path)
            val pathParams = PATH_PARAM.findAll(path).map { it.groupValues[1] }.toList()
            if (metadata != null) {
                val registered = PATH_PARAM.findAll(registeredPath).map { it.groupValues[1] }.toList()
                require(registered == pathParams) { "Conflicting path parameter names: $path and ${endpoint.path}" }
            }
            context.builder.path(path).operation(method) {
                if (documented == null && pathParams.isNotEmpty()) {
                    parameters {
                        pathParams.forEach { name ->
                            parameter(name = name, location = "path") { type("string") }
                        }
                    }
                }

                metadata?.configure(this)
                if (documented == null && !hasResponses()) {
                    responses { response("200") { description("OK") } }
                }
            }
        }

        context.builder.resolveComponentReferences { type -> schemaContext.componentSchema(type) }
    }

    private companion object {
        private val PATH_PARAM = Regex("[{]([^}]+)}")
    }
}
