package io.javalin.openapi.experimental

import com.sun.source.util.Trees
import io.javalin.introspection.AnnotationSet
import io.javalin.introspection.InternalIntrospectionApi
import io.javalin.introspection.PropertyProjection
import io.javalin.introspection.jap.JapTypeIntrospector
import javax.annotation.processing.Messager
import javax.annotation.processing.ProcessingEnvironment
import javax.annotation.processing.RoundEnvironment
import javax.lang.model.element.Element
import javax.lang.model.element.ExecutableElement
import javax.lang.model.element.TypeElement
import javax.lang.model.type.TypeKind
import javax.lang.model.type.TypeMirror
import javax.lang.model.util.Types
import javax.tools.Diagnostic.Kind
import javax.tools.Diagnostic.Kind.ERROR
import javax.tools.Diagnostic.Kind.NOTE
import javax.tools.Diagnostic.Kind.WARNING

class AnnotationProcessorContext(
    val parameters: OpenApiAnnotationProcessorParameters,
    val configuration: OpenApiAnnotationProcessorConfiguration,
    val env: ProcessingEnvironment,
    val trees: Trees?,
) : SchemaGenerationContext(configuration.simpleTypeMappings) {

    val types: Types = env.typeUtils
    var roundEnv: RoundEnvironment? = null

    override val embeddedTypeProcessors: List<EmbeddedTypeProcessor> get() = configuration.embeddedTypeProcessors

    override val introspector = JapTypeIntrospector(
        types = types,
        elements = env.elementUtils,
    ) { roundEnv }

    internal var hasErrors = false
        private set

    private class Source(val element: Element, annotations: AnnotationSet) : AnnotationSet by annotations

    fun annotationsOf(element: Element): AnnotationSet =
        Source(element, introspector.annotationsOf(element))

    private fun report(kind: Kind, message: String, source: AnnotationSet?) {
        val element = (source as? Source)?.element
        val path = element?.let { trees?.getPath(it) }
        when {
            path != null && trees != null -> trees.printMessage(kind, message, path.leaf, path.compilationUnit)
            else -> env.messager.printMessage(kind, message, element)
        }
    }

    override fun reportWarning(message: String, source: AnnotationSet?) {
        report(WARNING, message, source)
    }

    override fun reportError(message: String, source: AnnotationSet?) {
        this.hasErrors = true
        report(ERROR, message, source)
    }

    override fun reportDebug(message: String) {
        inDebug { it.printMessage(NOTE, message) }
    }

    fun TypeMirror.toOpenApiType(): OpenApiType =
        introspect(this)

    @OptIn(InternalIntrospectionApi::class)
    override fun acceptsProperty(type: OpenApiType, property: PropertyProjection): Boolean =
        configuration.propertyInSchemeFilter?.filter(this, type, property.source as Element) != false

    fun inDebug(body: (Messager) -> Unit) {
        if (configuration.debug) {
            body(env.messager)
        }
    }

    fun forTypeElement(name: String): TypeElement? =
        env.elementUtils.getTypeElement(name)

    fun isAssignable(implementation: TypeMirror, superclass: TypeMirror): Boolean =
        env.typeUtils.isAssignable(implementation, superclass)

    fun hasElement(type: TypeElement, element: Element): Boolean =
        when (element) {
            is ExecutableElement -> env.elementUtils.getAllMembers(type).let { members ->
                members.contains(element) ||
                    members
                        .filterIsInstance<ExecutableElement>()
                        .any { env.elementUtils.overrides(element, it, type) }
            }
            else -> false
        }

    fun getFullName(mirror: TypeMirror): String =
        when (mirror.kind) {
            TypeKind.DECLARED -> introspect(mirror).fullName
            else -> mirror.toString().substringBefore("<")
        }

    fun TypeMirror.getSimpleName(): String =
        getFullName().substringAfterLast(".")

    @JvmName("getFullNameExt")
    fun TypeMirror.getFullName(): String =
        getFullName(this)

}
