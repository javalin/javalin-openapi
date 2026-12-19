package io.javalin.openapi.processor

import io.javalin.openapi.experimental.ExperimentalCompileOpenApiConfiguration
import io.javalin.openapi.JsonSchema
import io.javalin.openapi.OpenApi
import io.javalin.openapi.OpenApis
import io.javalin.openapi.experimental.AnnotationProcessorContext
import io.javalin.openapi.experimental.OPENAPI_GROOVY_SCRIPT_PATH
import io.javalin.openapi.experimental.OPENAPI_INFO_TITLE
import io.javalin.openapi.experimental.OPENAPI_INFO_VERSION
import io.javalin.openapi.experimental.OpenApiAnnotationProcessorConfiguration
import io.javalin.openapi.experimental.OpenApiAnnotationProcessorParameters
import io.javalin.openapi.experimental.OpenApiAnnotationProcessorParameters.Info
import io.javalin.openapi.processor.configuration.OpenApiPrecompileScriptingEngine
import io.javalin.openapi.processor.generators.JsonSchemaGenerator
import io.javalin.openapi.processor.generators.OpenApiGenerator
import io.javalin.openapi.schema.OpenApiDocuments
import javax.annotation.processing.AbstractProcessor
import javax.annotation.processing.ProcessingEnvironment
import javax.annotation.processing.RoundEnvironment
import javax.lang.model.SourceVersion
import javax.lang.model.element.TypeElement
import javax.tools.Diagnostic.Kind.NOTE

open class OpenApiAnnotationProcessor : AbstractProcessor() {

    internal lateinit var context: AnnotationProcessorContext
        private set

    private val documents = OpenApiDocuments()
    private val openApiGenerator by lazy { OpenApiGenerator(context = context, documents = documents) }
    private val jsonSchemaGenerator by lazy { JsonSchemaGenerator(context = context, documents = documents) }

    @OptIn(ExperimentalCompileOpenApiConfiguration::class)
    override fun init(processingEnv: ProcessingEnvironment) {
        context = AnnotationProcessorContext(
            parameters = OpenApiAnnotationProcessorParameters(
                info = Info(
                    title = processingEnv.options[OPENAPI_INFO_TITLE] ?: "",
                    version = processingEnv.options[OPENAPI_INFO_VERSION] ?: ""
                )
            ),
            configuration = OpenApiAnnotationProcessorConfiguration(),
            env = processingEnv,
            trees = AnnotationProcessorTools.createTrees(processingEnv)
        )
        OpenApiPrecompileScriptingEngine(context).load()?.configure(context.configuration)
    }

    override fun process(annotations: Set<TypeElement>, roundEnv: RoundEnvironment): Boolean {
        if (roundEnv.processingOver()) {
            openApiGenerator.finish()
            return false
        }

        context.inDebug {
            it.printMessage(NOTE, "OpenApi | Debug mode enabled")
        }

        context.roundEnv = roundEnv
        try {
            openApiGenerator.generate(roundEnv)
            jsonSchemaGenerator.generate(roundEnv)
        } finally {
            context.roundEnv = null
        }

        return true
    }

    override fun getSupportedOptions(): Set<String> =
        setOf(
            OPENAPI_INFO_TITLE,
            OPENAPI_INFO_VERSION,
            OPENAPI_GROOVY_SCRIPT_PATH,
        )

    override fun getSupportedAnnotationTypes(): Set<String> =
        setOf(
            OpenApi::class.qualifiedName!!,
            OpenApis::class.qualifiedName!!,
            JsonSchema::class.qualifiedName!!,
        )

    override fun getSupportedSourceVersion(): SourceVersion =
        SourceVersion.latestSupported()

}
