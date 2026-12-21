package io.javalin.openapi.experimental.defaults

import com.fasterxml.jackson.databind.JsonNode
import io.javalin.openapi.experimental.EmbeddedTypeProcessor
import io.javalin.openapi.experimental.EmbeddedTypeProcessorContext
import io.javalin.openapi.experimental.StructureType.DICTIONARY
import io.javalin.openapi.experimental.processor.generators.addReference

class DictionaryEmbeddedTypeProcessor : EmbeddedTypeProcessor {

    override fun process(context: EmbeddedTypeProcessorContext): Boolean {
        if (context.type.structureType != DICTIONARY) {
            return false
        }

        context.scheme.put("type", "object")
        val result = context.parentContext.typeSchemaGenerator.createEmbeddedTypeDescription(
            type = context.type.generics[1],
            nullable = context.type.generics[1].nullable,
            inlineRefs = context.inlineRefs,
            requiresNonNulls = context.requiresNonNulls,
        )
        result.references.forEach { context.references.addReference(it) }
        context.scheme.set<JsonNode>("additionalProperties", result.json)
        return true
    }
}
