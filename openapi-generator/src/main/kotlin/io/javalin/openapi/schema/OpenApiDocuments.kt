package io.javalin.openapi.schema

import com.fasterxml.jackson.databind.JsonNode
import io.javalin.openapi.OpenApiLoader
import io.javalin.openapi.experimental.processor.shared.createObjectNode
import io.javalin.openapi.experimental.processor.shared.jsonMapper

class OpenApiDocuments {

    internal val versionNames = mutableMapOf<String, String>()
    internal val versions = linkedMapOf<String, OpenApiSchemaBuilder>()
    internal val operations = linkedSetOf<String>()

    private val schemas = linkedMapOf<String, String>()

    internal fun addJsonSchema(name: String, content: String) {
        schemas[name] = content
    }

    fun writeTo(owners: Set<String> = emptySet(), write: (path: String, content: String) -> Unit) {
        if (schemas.isNotEmpty()) {
            schemas.forEach { (name, content) -> write("json-schemes/$name", content) }
            write("json-schemes/index", schemas.keys.joinToString("\n"))
        }
        if (versions.isEmpty() && owners.isEmpty()) return

        val names = versions.map { (version, document) ->
            val name = "openapi-$version.json"
            write("openapi-plugin/$name", document.toJson())
            name
        }
        if (names.isNotEmpty()) write("openapi-plugin/.index", names.joinToString("\n"))

        val metadata =
            createObjectNode()
                .putPOJO("operations", operations)
                .putPOJO("components", versions.mapValues { it.value.componentTypes })
        if (owners.isNotEmpty()) metadata.putPOJO("owners", owners)
        write(METADATA, metadata.toString())
    }

    companion object {
        private const val METADATA = "openapi-plugin/.metadata"

        fun load(classLoader: ClassLoader): Map<String, OpenApiSchemaBuilder> {
            val operations = mutableSetOf<String>()
            var components: JsonNode? = null
            val documents = OpenApiLoader(classLoader).loadOpenApiSchemesWithMetadata { json, selected ->
                val metadata = jsonMapper.readTree(json)
                metadata.path("operations").mapTo(operations) { it.asText() }
                if (selected) components = metadata.path("components")
            }

            val versions = documents.mapValues { (_, json) -> OpenApiSchemaBuilder.fromJson(json) }
            versions.values.flatMapTo(operations) { it.operations() }
            for ((version, builder) in versions) {
                builder.declaredOperations = operations
                val identities = components?.path(version) ?: continue
                for ((name, identity) in identities.properties()) {
                    if (builder.hasComponentSchema(name)) {
                        builder.componentTypes[name] = identity.asText()
                    }
                }
            }
            return versions
        }
    }
}
