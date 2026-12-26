package io.javalin.openapi.experimental.defaults

import io.javalin.openapi.experimental.EmbeddedTypeProcessor
import io.javalin.openapi.experimental.EmbeddedTypeProcessorContext
import io.javalin.openapi.experimental.StructureType.ARRAY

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
        context.childSchema("items", itemType)
        return true
    }
}
