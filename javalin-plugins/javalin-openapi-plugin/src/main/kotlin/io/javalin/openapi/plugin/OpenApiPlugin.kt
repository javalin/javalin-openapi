package io.javalin.openapi.plugin

import com.fasterxml.jackson.databind.node.ObjectNode
import io.javalin.config.JavalinState
import io.javalin.openapi.OpenApiLoader
import io.javalin.openapi.experimental.processor.shared.jsonMapper
import io.javalin.openapi.schema.OpenApiDocuments
import io.javalin.plugin.Plugin
import java.util.function.Consumer

open class OpenApiPlugin(
    userConfig: Consumer<OpenApiPluginConfiguration>,
) : Plugin<OpenApiPluginConfiguration>(userConfig, OpenApiPluginConfiguration()) {

    override fun repeatable(): Boolean =
        true

    override fun onStart(state: JavalinState) {
        state.routes.get(
            pluginConfig.documentationPath,
            OpenApiHandler(createDocumentation(state)),
            *pluginConfig.roles
        )
    }

    private fun createDocumentation(state: JavalinState): Lazy<Map<String, Result<String>>> =
        lazy {
            val classLoader = pluginConfig.resourceClassLoader ?: OpenApiLoader::class.java.classLoader
            OpenApiDocuments.load(classLoader).mapValues { (version, builder) ->
                try {
                    val context = OpenApiHookContext(version = version, builder = builder, state = state)
                    Result.success(render(context))
                } catch (failure: Exception) {
                    Result.failure(failure)
                }
            }
        }

    private fun render(context: OpenApiHookContext): String {
        pluginConfig.hooks.forEach { it.apply(context) }
        pluginConfig.definitionConfiguration?.accept(context.version, context.builder)

        val json = when {
            pluginConfig.prettyOutputEnabled -> context.builder.toJson()
            else -> context.builder.toCompactJson()
        }

        return when (val processor = pluginConfig.definitionProcessor) {
            null -> json
            else -> processor.process(jsonMapper.readTree(json) as ObjectNode)
        }
    }

}
