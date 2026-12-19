package io.javalin.openapi.processor.generators

import io.javalin.openapi.JsonSchema
import io.javalin.openapi.experimental.AnnotationProcessorContext
import io.javalin.openapi.schema.OpenApiDocuments
import javax.annotation.processing.RoundEnvironment
import javax.lang.model.element.Element

class JsonSchemaGenerator(
    private val context: AnnotationProcessorContext,
    private val documents: OpenApiDocuments,
) {

    fun generate(roundEnvironment: RoundEnvironment) {
        val elements =
            roundEnvironment
                .getElementsAnnotatedWith(JsonSchema::class.java)
                .filter { it.getAnnotation(JsonSchema::class.java)!!.generateResource }

        for (element in elements) {
            documents.addJsonSchema(name = element.toString(), content = generate(element))
        }
    }

    private fun generate(element: Element): String =
        with(context) {
            typeSchemaGenerator.createTypeSchema(
                type = element.asType().toOpenApiType(),
                inlineRefs = true,
            ).toJsonSchemaString()
        }

}
