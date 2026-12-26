package io.javalin.openapi.experimental

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import io.javalin.openapi.experimental.processor.generators.PropertyComposition
import io.javalin.openapi.experimental.processor.generators.addReference

data class EmbeddedTypeProcessorContext(
    val parentContext: SchemaGenerationContext,
    val scheme: ObjectNode,
    val references: MutableSet<OpenApiType>,
    val type: OpenApiType,
    val inlineRefs: Boolean = false,
    val requiresNonNulls: Boolean = true,
    val composition: PropertyComposition? = null,
    val extra: Map<String, Any?> = emptyMap(),
) {
    internal fun childSchema(key: String, child: OpenApiType) {
        val result = parentContext.typeSchemaGenerator.createEmbeddedTypeDescription(
            type = child,
            nullable = child.nullable,
            inlineRefs = inlineRefs,
            requiresNonNulls = requiresNonNulls,
        )
        result.references.forEach { references.addReference(it) }
        scheme.set<JsonNode>(key, result.json)
    }
}

fun interface EmbeddedTypeProcessor {
    fun process(context: EmbeddedTypeProcessorContext): Boolean
}
