package io.javalin.openapi.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.processing.SymbolProcessorProvider
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import io.javalin.openapi.JsonSchema
import io.javalin.openapi.OpenApi
import io.javalin.openapi.OpenApis
import io.javalin.openapi.experimental.OPENAPI_INFO_TITLE
import io.javalin.openapi.experimental.OPENAPI_INFO_VERSION
import io.javalin.openapi.schema.OpenApiDocuments
import io.javalin.openapi.schema.OpenApiSchemaGenerator

class OpenApiSymbolProcessor(
    private val codeGenerator: CodeGenerator,
    private val logger: KSPLogger,
    private val options: Map<String, String>,
) : SymbolProcessor {

    private val documents = OpenApiDocuments()

    override fun process(resolver: Resolver): List<KSAnnotated> {
        val context = KspSchemaContext(resolver = resolver, logger = logger)
        generateJsonSchemas(resolver = resolver, context = context)
        generateOpenApiDocuments(resolver = resolver, context = context)
        return emptyList()
    }

    private fun generateJsonSchemas(resolver: Resolver, context: KspSchemaContext) {
        val declarations =
            resolver
                .getSymbolsWithAnnotation(JsonSchema::class.qualifiedName!!)
                .filterIsInstance<KSClassDeclaration>()

        for (declaration in declarations) {
            val type = context.introspect(declaration.asStarProjectedType())
            val annotation = context.annotationsOf(type).find(JsonSchema::class.java)
            if (annotation?.get("generateResource")?.asBoolean() == false) {
                continue
            }

            val name = declaration.qualifiedName?.asString() ?: type.fullName
            val schema = context.typeSchemaGenerator.createTypeSchema(type, inlineRefs = true)
            documents.addJsonSchema(name = name, content = schema.toJsonSchemaString())
        }
    }

    private fun generateOpenApiDocuments(resolver: Resolver, context: KspSchemaContext) {
        val routes =
            (resolver.getSymbolsWithAnnotation(OpenApi::class.qualifiedName!!) +
                resolver.getSymbolsWithAnnotation(OpenApis::class.qualifiedName!!))
                .distinct()
                .flatMap { annotated ->
                    context
                        .annotationsOf(annotated)
                        .findAll(OpenApi::class.java)
                        .map { it.values }
                }
                .toList()

        if (routes.isEmpty()) {
            return
        }

        val generator = OpenApiSchemaGenerator(
            context = context,
            title = options[OPENAPI_INFO_TITLE] ?: "",
            version = options[OPENAPI_INFO_VERSION] ?: "",
        )

        generator.generateVersionedSchemas(routes = routes, documents = documents)
    }

    override fun finish() {
        documents.writeTo(::writeResource)
    }

    private fun writeResource(path: String, content: String) {
        codeGenerator
            .createNewFileByPath(Dependencies.ALL_FILES, path, extensionName = "")
            .use { it.write(content.toByteArray()) }
    }
}

class OpenApiSymbolProcessorProvider : SymbolProcessorProvider {
    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor =
        OpenApiSymbolProcessor(
            codeGenerator = environment.codeGenerator,
            logger = environment.logger,
            options = environment.options,
        )
}
