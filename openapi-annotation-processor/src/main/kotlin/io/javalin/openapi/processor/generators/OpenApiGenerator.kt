package io.javalin.openapi.processor.generators

import io.javalin.openapi.OpenApi
import io.javalin.openapi.OpenApis
import io.javalin.openapi.experimental.AnnotationProcessorContext
import io.javalin.openapi.experimental.processor.shared.saveResource
import io.javalin.openapi.schema.OpenApiDocuments
import io.javalin.openapi.schema.OpenApiSchemaGenerator
import io.swagger.v3.parser.OpenAPIV3Parser
import io.swagger.v3.parser.core.models.ParseOptions
import javax.annotation.processing.RoundEnvironment
import javax.tools.Diagnostic
import javax.tools.Diagnostic.Kind.WARNING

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
        val routes =
            listOf(
                roundEnvironment.getElementsAnnotatedWith(OpenApis::class.java),
                roundEnvironment.getElementsAnnotatedWith(OpenApi::class.java),
            )
                .flatten()
                .flatMap { element ->
                    context
                        .annotationsOf(element)
                        .findAll(OpenApi::class.java)
                        .map { it.values }
                }

        schemaGenerator.generateVersionedSchemas(routes = routes, documents = documents)
    }

    fun finish() {
        documents.writeTo { path, content ->
            val resource = context.env.filer.saveResource(context, path, content) ?: return@writeTo
            if (context.configuration.validateWithParser && path.startsWith("openapi-plugin/") && path.endsWith(".json")) {
                val parsed = OpenAPIV3Parser().readLocation(resource.toUri().toString(), emptyList(), ParseOptions())
                if (parsed.messages.isNotEmpty()) {
                    context.env.messager.printMessage(Diagnostic.Kind.NOTE, "OpenApi Validation Warnings :: ${parsed.messages.size}")
                    parsed.messages.forEach { context.env.messager.printMessage(WARNING, it) }
                }
            }
        }
    }
}
