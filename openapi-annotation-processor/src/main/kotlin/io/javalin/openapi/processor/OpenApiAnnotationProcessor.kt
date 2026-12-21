package io.javalin.openapi.processor

import io.javalin.openapi.experimental.ExperimentalCompileOpenApiConfiguration
import io.javalin.openapi.DiscriminatorMappingName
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
import javax.lang.model.element.Element
import javax.lang.model.element.TypeElement
import javax.tools.Diagnostic.Kind.NOTE

open class OpenApiAnnotationProcessor : AbstractProcessor() {

    internal lateinit var context: AnnotationProcessorContext
        private set

    private val declarations = linkedMapOf<Class<out Annotation>, MutableSet<Element>>()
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
        if (!roundEnv.processingOver()) {
            context.inDebug { it.printMessage(NOTE, "OpenApi | Debug mode enabled") }
            for (type in listOf(OpenApi::class.java, OpenApis::class.java, JsonSchema::class.java, DiscriminatorMappingName::class.java)) {
                val elements = roundEnv.getElementsAnnotatedWith(type)
                declarations.getOrPut(type) { linkedSetOf() }.addAll(elements)
                for (element in elements) {
                    context.trees?.getPath(element)?.let { context.locations[element] = it }
                }
            }
            return false
        }

        val allRounds = object : RoundEnvironment by roundEnv {
            override fun getElementsAnnotatedWith(type: Class<out Annotation>): Set<Element> =
                declarations[type].orEmpty()
        }
        context.roundEnv = allRounds
        try {
            openApiGenerator.generate(allRounds)
            jsonSchemaGenerator.generate(allRounds)
            openApiGenerator.finish()
        } finally {
            context.roundEnv = null
            declarations.clear()
            context.locations.clear()
        }
        return false
    }

    override fun getSupportedOptions(): Set<String> =
        setOf(
            OPENAPI_INFO_TITLE,
            OPENAPI_INFO_VERSION,
            OPENAPI_GROOVY_SCRIPT_PATH,
        )

    // javac otherwise skips the processor when the last annotated declaration is removed.
    override fun getSupportedAnnotationTypes(): Set<String> =
        setOf("*")

    override fun getSupportedSourceVersion(): SourceVersion =
        SourceVersion.latestSupported()

}
