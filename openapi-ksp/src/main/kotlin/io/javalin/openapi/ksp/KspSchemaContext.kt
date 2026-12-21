package io.javalin.openapi.ksp

import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSAnnotated
import io.javalin.introspection.AnnotationSet
import io.javalin.introspection.PropertyProjection
import io.javalin.introspection.ksp.KspTypeIntrospector
import io.javalin.openapi.OpenApiByFields
import io.javalin.openapi.experimental.SchemaGenerationContext
import io.javalin.openapi.experimental.OpenApiType

internal class KspSchemaContext(
    resolver: Resolver,
    private val logger: KSPLogger,
) : SchemaGenerationContext() {

    public override val introspector = KspTypeIntrospector(resolver)

    private class Source(val symbol: KSAnnotated, annotations: AnnotationSet) : AnnotationSet by annotations

    fun annotationsOf(annotated: KSAnnotated): AnnotationSet =
        Source(annotated, introspector.annotationsOf(annotated))

    override fun propertiesOf(type: OpenApiType): List<PropertyProjection> {
        if (annotationsOf(type).find(OpenApiByFields::class.java)?.get("only")?.asBoolean() == true) {
            logger.error(
                "KSP does not support @OpenApiByFields(only = true). " +
                    "Use APT/Kapt for field-only schema generation, or remove only = true."
            )
            return emptyList()
        }

        return super.propertiesOf(type)
    }

    override fun reportWarning(message: String, source: AnnotationSet?) {
        logger.warn(message, (source as? Source)?.symbol)
    }

    override fun reportError(message: String, source: AnnotationSet?) {
        logger.error(message, (source as? Source)?.symbol)
    }

}
