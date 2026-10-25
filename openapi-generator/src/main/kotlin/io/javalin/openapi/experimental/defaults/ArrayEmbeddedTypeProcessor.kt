package io.javalin.openapi.experimental.defaults

import com.fasterxml.jackson.databind.JsonNode
import io.javalin.openapi.experimental.EmbeddedTypeProcessor
import io.javalin.openapi.experimental.EmbeddedTypeProcessorContext
import io.javalin.openapi.experimental.InternalOpenApiTypeApi
import io.javalin.openapi.experimental.OpenApiType
import io.javalin.openapi.experimental.StructureType.ARRAY
import io.javalin.openapi.experimental.processor.generators.addReference

class ArrayEmbeddedTypeProcessor : EmbeddedTypeProcessor {

    @OptIn(InternalOpenApiTypeApi::class)
    override fun process(context: EmbeddedTypeProcessorContext): Boolean {
        if (context.type.structureType != ARRAY) {
            return false
        }

        if (context.type.simpleName == "Byte") {
            context.scheme.put("type", "string")
            context.scheme.put("format", "binary")
            return true
        }

        context.scheme.put("type", "array")
        val itemType = OpenApiType(
            simpleName = context.type.simpleName,
            fullName = context.type.fullName,
            generics = context.type.generics,
            extra = context.type.extra,
            handle = context.type.handle,
        )
        val result = context.parentContext.typeSchemaGenerator.createEmbeddedTypeDescription(
            type = itemType,
            inlineRefs = context.inlineRefs,
            requiresNonNulls = context.requiresNonNulls,
        )
        result.references.forEach { context.references.addReference(it) }
        context.scheme.set<JsonNode>("items", result.json)
        return true
    }
}
