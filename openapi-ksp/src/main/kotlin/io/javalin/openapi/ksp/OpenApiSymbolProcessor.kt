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
import io.javalin.introspection.ksp.UnresolvedTypeException
import io.javalin.introspection.ksp.UnsupportedRecordException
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

    private var documents = OpenApiDocuments()
    private var unresolved: String? = null

    override fun process(resolver: Resolver): List<KSAnnotated> {
        val context = KspSchemaContext(resolver = resolver, logger = logger)
        val introspector = context.introspector
        val schemas =
            introspector
                .symbolsAnnotatedWith(JsonSchema::class.java)
                .filterIsInstance<KSClassDeclaration>()
                .toList()
        val routes =
            introspector
                .symbolsAnnotatedWith(OpenApi::class.java, OpenApis::class.java)
                .toList()

        this.documents = OpenApiDocuments()
        this.unresolved = null
        try {
            val generator = OpenApiSchemaGenerator(
                context = context,
                title = options[OPENAPI_INFO_TITLE] ?: "",
                version = options[OPENAPI_INFO_VERSION] ?: "",
            )
            for (declaration in schemas) {
                generator.generateJsonSchema(
                    name = declaration.qualifiedName?.asString() ?: declaration.simpleName.asString(),
                    annotations = context.annotationsOf(declaration),
                    documents = documents,
                ) { context.introspect(declaration.asStarProjectedType()) }
            }

            generator.generateVersionedSchemas(routes.map(context::annotationsOf), documents)
        } catch (failure: UnresolvedTypeException) {
            this.unresolved = failure.type
            return (schemas + routes).distinct()
        } catch (failure: UnsupportedRecordException) {
            logger.error(
                "KSP cannot read record component annotations on ${failure.type}. Use APT/Kapt or compile the record separately."
            )
        }
        return emptyList()
    }

    override fun finish() {
        when (val type = unresolved) {
            null -> documents.writeTo(write = ::writeResource)
            else -> logger.error("OpenAPI could not resolve $type")
        }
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
