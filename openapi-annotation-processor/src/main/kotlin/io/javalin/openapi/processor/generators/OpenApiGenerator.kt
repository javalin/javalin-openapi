package io.javalin.openapi.processor.generators

import io.javalin.openapi.JsonSchema
import io.javalin.openapi.OpenApi
import io.javalin.openapi.OpenApis
import io.javalin.openapi.experimental.AnnotationProcessorContext
import io.javalin.openapi.experimental.processor.shared.outputResource
import io.javalin.openapi.experimental.processor.shared.saveResource
import io.javalin.openapi.schema.OpenApiDocuments
import io.javalin.openapi.schema.OpenApiSchemaGenerator
import io.swagger.v3.parser.OpenAPIV3Parser
import io.swagger.v3.parser.core.models.ParseOptions
import javax.annotation.processing.RoundEnvironment
import javax.tools.Diagnostic
import javax.tools.Diagnostic.Kind.WARNING

internal class OpenApiGenerator(private val context: AnnotationProcessorContext) {

    private val schemaGenerator = OpenApiSchemaGenerator(
        context = context,
        title = context.parameters.info.title,
        version = context.parameters.info.version,
    )

    fun generate(roundEnvironment: RoundEnvironment, owners: Set<String>) {
        val documents = OpenApiDocuments()
        val routes = roundEnvironment.getElementsAnnotatedWith(OpenApis::class.java) +
            roundEnvironment.getElementsAnnotatedWith(OpenApi::class.java)
        schemaGenerator.generateVersionedSchemas(routes.map(context::annotationsOf), documents)

        for (element in roundEnvironment.getElementsAnnotatedWith(JsonSchema::class.java)) {
            schemaGenerator.generateJsonSchema(
                name = element.toString(),
                annotations = context.annotationsOf(element),
                documents = documents,
            ) { context.introspect(element.asType()) }
        }

        if (context.hasErrors) return

        val stale = mutableSetOf("json-schemes/index", "openapi-plugin/.index", "openapi-plugin/.metadata")
        documents.writeTo(owners = owners) { path, content ->
            stale.remove(path)
            saveResource(path, content)
        }
        for (path in stale) {
            context.env.filer.outputResource(path)?.close() ?: continue
            val empty = when (path) {
                "openapi-plugin/.metadata" -> "{}"
                else -> ""
            }
            saveResource(path, empty)
        }
    }

    private fun saveResource(path: String, content: String) {
        val resource = context.env.filer.saveResource(context, path, content) ?: return
        if (!context.configuration.validateWithParser || !path.startsWith("openapi-plugin/") || !path.endsWith(".json")) return

        val parsed = OpenAPIV3Parser().readLocation(resource.toUri().toString(), emptyList(), ParseOptions())
        if (parsed.messages.isNotEmpty()) {
            context.env.messager.printMessage(Diagnostic.Kind.NOTE, "OpenApi Validation Warnings :: ${parsed.messages.size}")
            parsed.messages.forEach { context.env.messager.printMessage(WARNING, it) }
        }
    }
}
