package io.javalin.openapi.dynamic.hook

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

    internal fun ignores(endpoint: Endpoint): Boolean =
        (ignoreDefaultRoutes && endpoint.handler is OpenApiPluginRouteHandler) ||
            ignoredPathPrefixes.any { endpoint.path.matchesPathPrefix(it) }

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

        for (handler in context.state.internalRouter.allHttpHandlers()) {
            val endpoint = handler.endpoint
            if (!endpoint.method.isHttpMethod || config.ignores(endpoint)) {
                continue
            }

            val path = formatOpenApiPath(endpoint.path)
            val method = endpoint.method.name().lowercase()
            val metadata = endpoint.metadata(OpenApiMetadata::class.java)
            val operationAlreadyDocumented = context.builder.hasOperation(path, method)

            when {
                operationAlreadyDocumented && metadata == null -> continue
                !operationAlreadyDocumented && context.builder.wasDeclared(path, method) -> continue
            }

            val pathParams = PATH_PARAM.findAll(path).map { it.groupValues[1] }.toList()
            context.builder.path(path).operation(method) {
                if (!operationAlreadyDocumented && pathParams.isNotEmpty()) {
                    parameters {
                        pathParams.forEach { name ->
                            parameter(name = name, location = "path", required = true) { type("string") }
                        }
                    }
                }

                metadata?.configure(this)
                if (!operationAlreadyDocumented && !hasResponses()) {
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
