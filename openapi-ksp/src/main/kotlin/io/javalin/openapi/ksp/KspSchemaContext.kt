package io.javalin.openapi.ksp

import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSAnnotated
import io.javalin.introspection.AnnotationSet
import io.javalin.introspection.PropertyProjection
import io.javalin.introspection.ksp.KspTypeIntrospector
import io.javalin.openapi.OpenApiByFields
import io.javalin.openapi.Visibility
import io.javalin.openapi.experimental.OpenApiType
import io.javalin.openapi.experimental.SchemaGenerationContext

internal class KspSchemaContext(
    resolver: Resolver,
    private val logger: KSPLogger,
) : SchemaGenerationContext() {

    public override val introspector = KspTypeIntrospector(resolver)

    private class Source(val symbol: KSAnnotated, annotations: AnnotationSet) : AnnotationSet by annotations

    fun annotationsOf(annotated: KSAnnotated): AnnotationSet =
        Source(annotated, introspector.annotationsOf(annotated))

    override fun propertiesOf(type: OpenApiType): List<PropertyProjection> {
        val byFields = annotationsOf(type).find(OpenApiByFields::class.java)
        val unsupported = when {
            byFields?.get("only")?.asBoolean() == true -> "only = true"
            byFields?.get("value")?.asString() == Visibility.PRIVATE.name -> "Visibility.PRIVATE"
            else -> return super.propertiesOf(type)
        }
        logger.error("KSP does not support @OpenApiByFields($unsupported) on ${type.fullName}. Use APT/Kapt for Java field access.")
        return emptyList()
    }

    override fun reportWarning(message: String, source: AnnotationSet?) {
        logger.warn(message, (source as? Source)?.symbol)
    }

    override fun reportError(message: String, source: AnnotationSet?) {
        logger.error(message, (source as? Source)?.symbol)
    }

}
