package io.javalin.openapi.experimental.defaults

import io.javalin.openapi.experimental.EmbeddedTypeProcessor
import io.javalin.openapi.experimental.EmbeddedTypeProcessorContext
import io.javalin.openapi.experimental.StructureType.DICTIONARY

class DictionaryEmbeddedTypeProcessor : EmbeddedTypeProcessor {

    override fun process(context: EmbeddedTypeProcessorContext): Boolean {
        if (context.type.structureType != DICTIONARY) {
            return false
        }

        context.scheme.put("type", "object")
        context.childSchema("additionalProperties", context.type.generics[1])
        return true
    }
}
