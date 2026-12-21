package io.javalin.openapi.processor.generators

import io.javalin.openapi.OpenApi
import io.javalin.openapi.OpenApis
import io.javalin.openapi.experimental.AnnotationProcessorContext
import io.javalin.openapi.experimental.processor.shared.saveResource
import io.javalin.openapi.schema.OpenApiDocuments
import io.javalin.openapi.schema.OpenApiSchemaGenerator
import io.swagger.v3.parser.OpenAPIV3Parser
import io.swagger.v3.parser.core.models.ParseOptions
import java.io.IOException
import javax.annotation.processing.RoundEnvironment
import javax.tools.Diagnostic
import javax.tools.Diagnostic.Kind.WARNING
import javax.tools.StandardLocation.CLASS_OUTPUT

internal class OpenApiGenerator(
    private val context: AnnotationProcessorContext,
    private val documents: OpenApiDocuments,
) {

    private val schemaGenerator = OpenApiSchemaGenerator(
        context = context,
        title = context.parameters.info.title,
        version = context.parameters.info.version,
    )

    fun generate(roundEnvironment: RoundEnvironment) {
        val elements = roundEnvironment.getElementsAnnotatedWith(OpenApis::class.java) +
            roundEnvironment.getElementsAnnotatedWith(OpenApi::class.java)
        schemaGenerator.generateVersionedSchemas(elements.map(context::annotationsOf), documents)
    }

    fun finish() {
        val stale = mutableSetOf("json-schemes/index", "openapi-plugin/.index", "openapi-plugin/.metadata")

        documents.writeTo { path, content ->
            stale.remove(path)
            val resource = context.env.filer.saveResource(context, path, content) ?: return@writeTo
            if (context.configuration.validateWithParser && path.startsWith("openapi-plugin/") && path.endsWith(".json")) {
                val parsed = OpenAPIV3Parser().readLocation(resource.toUri().toString(), emptyList(), ParseOptions())
                if (parsed.messages.isNotEmpty()) {
                    context.env.messager.printMessage(Diagnostic.Kind.NOTE, "OpenApi Validation Warnings :: ${parsed.messages.size}")
                    parsed.messages.forEach { context.env.messager.printMessage(WARNING, it) }
                }
            }
        }
        for (path in stale) {
            try {
                context.env.filer.getResource(CLASS_OUTPUT, "", path).openInputStream().close()
            } catch (_: IOException) {
                continue
            }
            val empty = when (path) {
                "openapi-plugin/.metadata" -> "{}"
                else -> ""
            }
            context.env.filer.saveResource(context, path, empty)
        }
    }
}
