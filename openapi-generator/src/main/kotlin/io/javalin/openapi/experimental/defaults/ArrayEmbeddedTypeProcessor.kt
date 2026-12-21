package io.javalin.openapi.experimental.defaults

import com.fasterxml.jackson.databind.JsonNode
import io.javalin.openapi.experimental.EmbeddedTypeProcessor
import io.javalin.openapi.experimental.EmbeddedTypeProcessorContext
import io.javalin.openapi.experimental.StructureType.ARRAY
import io.javalin.openapi.experimental.processor.generators.addReference

class ArrayEmbeddedTypeProcessor : EmbeddedTypeProcessor {

    override fun process(context: EmbeddedTypeProcessorContext): Boolean {
        if (context.type.structureType != ARRAY) {
            return false
        }

        val itemType = context.type.generics.single()
        if (context.type.fullName.endsWith("[]") && itemType.fullName == "java.lang.Byte") {
            context.scheme.put("type", "string")
            context.scheme.put("format", "binary")
            return true
        }

        context.scheme.put("type", "array")
        val result = context.parentContext.typeSchemaGenerator.createEmbeddedTypeDescription(
            type = itemType,
            nullable = itemType.nullable,
            inlineRefs = context.inlineRefs,
            requiresNonNulls = context.requiresNonNulls,
        )
        result.references.forEach { context.references.addReference(it) }
        context.scheme.set<JsonNode>("items", result.json)
        return true
    }
}
