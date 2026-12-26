package io.javalin.openapi.processor

import io.javalin.openapi.DiscriminatorMappingName
import io.javalin.openapi.JsonSchema
import io.javalin.openapi.OpenApi
import io.javalin.openapi.OpenApis
import io.javalin.openapi.experimental.AnnotationProcessorContext
import io.javalin.openapi.experimental.ExperimentalCompileOpenApiConfiguration
import io.javalin.openapi.experimental.OPENAPI_GROOVY_SCRIPT_PATH
import io.javalin.openapi.experimental.OPENAPI_INFO_TITLE
import io.javalin.openapi.experimental.OPENAPI_INFO_VERSION
import io.javalin.openapi.experimental.OpenApiAnnotationProcessorConfiguration
import io.javalin.openapi.experimental.OpenApiAnnotationProcessorParameters
import io.javalin.openapi.experimental.OpenApiAnnotationProcessorParameters.Info
import io.javalin.openapi.experimental.processor.shared.jsonMapper
import io.javalin.openapi.experimental.processor.shared.outputResource
import io.javalin.openapi.processor.configuration.OpenApiPrecompileScriptingEngine
import io.javalin.openapi.processor.generators.OpenApiGenerator
import javax.annotation.processing.AbstractProcessor
import javax.annotation.processing.ProcessingEnvironment
import javax.annotation.processing.RoundEnvironment
import javax.lang.model.SourceVersion
import javax.lang.model.element.Element
import javax.lang.model.element.TypeElement
import javax.tools.Diagnostic.Kind.NOTE
import javax.tools.Diagnostic.Kind.WARNING

open class OpenApiAnnotationProcessor : AbstractProcessor() {

    internal lateinit var context: AnnotationProcessorContext
        private set

    private val roots = mutableSetOf<String>()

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
            roundEnv.rootElements.filterIsInstance<TypeElement>().mapTo(roots) { it.qualifiedName.toString() }
            return annotations.isNotEmpty() && annotations.all {
                context.env.elementUtils.getPackageOf(it).qualifiedName.contentEquals("io.javalin.openapi")
            }
        }

        if (roundEnv.errorRaised() || !includeUnchangedRoots()) return false

        val allRounds = object : RoundEnvironment by roundEnv {
            val owners = linkedSetOf<String>()
            private val declarations =
                listOf(OpenApi::class.java, OpenApis::class.java, JsonSchema::class.java, DiscriminatorMappingName::class.java)
                    .associate { it.name to linkedSetOf<Element>() }

            fun collectAnnotations(element: Element, owner: String) {
                for (annotation in element.annotationMirrors) {
                    val annotated = declarations[annotation.annotationType.toString()] ?: continue
                    annotated.add(element)
                    owners.add(owner)
                }
                if (element is TypeElement) {
                    element.enclosedElements.forEach { collectAnnotations(it, owner) }
                }
            }

            override fun getElementsAnnotatedWith(type: Class<out Annotation>): Set<Element> =
                declarations[type.name].orEmpty()
        }
        try {
            // Resolve members after other processors have generated their referenced types.
            for (name in roots) {
                val type = context.forTypeElement(name)
                if (type == null) {
                    context.env.messager.printMessage(WARNING, "Cannot load $name. Clean and rebuild to update OpenAPI documents.")
                    return false
                }
                allRounds.collectAnnotations(element = type, owner = name)
            }
            context.roundEnv = allRounds
            OpenApiGenerator(context).generate(roundEnvironment = allRounds, owners = allRounds.owners)
        } finally {
            context.roundEnv = null
            roots.clear()
        }
        return false
    }

    private fun includeUnchangedRoots(): Boolean {
        val filer = context.env.filer
        val previous = filer.outputResource("openapi-plugin/.metadata")?.use { jsonMapper.readTree(it).get("owners") }
        if (previous == null) {
            val indexes = listOf("openapi-plugin/.index", "json-schemes/index")
            if (indexes.none { path -> filer.outputResource(path)?.use { it.read() != -1 } == true }) return true
            context.env.messager.printMessage(WARNING, "Clean and rebuild to upgrade existing OpenAPI documents.")
            return false
        }

        for (owner in previous) {
            val name = owner.asText()
            if (name in roots) continue

            // Only reuse classes from this output, never a namesake from a dependency.
            val path = name.replace('.', '/') + ".class"
            filer.outputResource(path)?.close() ?: continue
            roots.add(name)
        }
        return true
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

// A wildcard processor cannot claim only its own annotations in a mixed round.
internal class OpenApiAnnotationClaimer : AbstractProcessor() {
    override fun getSupportedAnnotationTypes(): Set<String> =
        setOf("io.javalin.openapi.*")

    override fun getSupportedSourceVersion(): SourceVersion =
        SourceVersion.latestSupported()

    override fun process(annotations: Set<TypeElement>, roundEnv: RoundEnvironment): Boolean =
        true
}
