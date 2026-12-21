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

    fun addJsonSchema(name: String, content: String) {
        schemas[name] = content
    }

    fun writeTo(write: (path: String, content: String) -> Unit) {
        if (schemas.isNotEmpty()) {
            schemas.forEach { (name, content) -> write("json-schemes/$name", content) }
            write("json-schemes/index", schemas.keys.joinToString("\n"))
        }
        if (versions.isEmpty()) return

        val names = versions.map { (version, document) ->
            val name = "openapi-$version.json"
            write("openapi-plugin/$name", document.toJson())
            name
        }
        write("openapi-plugin/.index", names.joinToString("\n"))

        val metadata =
            createObjectNode()
                .putPOJO("operations", operations)
                .putPOJO("components", versions.mapValues { it.value.componentTypes })
        write(METADATA, metadata.toString())
    }

    companion object {
        private const val METADATA = "openapi-plugin/.metadata"

        fun load(classLoader: ClassLoader): Map<String, OpenApiSchemaBuilder> {
            fun directory(resource: String): String? =
                classLoader.getResource(resource)?.toExternalForm()?.substringBeforeLast('/')

            val versions =
                OpenApiLoader(classLoader)
                    .loadOpenApiSchemes()
                    .mapValues { (_, json) -> OpenApiSchemaBuilder.fromJson(json) }

            val origin = directory("openapi-plugin/.index")
            val operations = versions.values.flatMapTo(mutableSetOf()) { it.operations() }
            val owners = classLoader.getResources("openapi-plugin/.index").asSequence()
                .map { it.toExternalForm().substringBeforeLast('/') }
                .toSet()
            var metadata: JsonNode? = null
            for (resource in classLoader.getResources(METADATA).asSequence()) {
                val owner = resource.toExternalForm().substringBeforeLast('/')
                if (owner !in owners) continue
                val data = resource.openStream().use { jsonMapper.readTree(it) }
                if (owner == origin) metadata = data
                data.path("operations").mapTo(operations) { it.asText() }
            }

            for ((version, builder) in versions) {
                builder.declaredOperations = operations
                if (metadata == null || origin != directory("openapi-plugin/openapi-$version.json")) continue

                for ((name, identity) in metadata.path("components").path(version).properties()) {
                    if (builder.hasComponentSchema(name)) {
                        builder.componentTypes[name] = identity.asText()
                    }
                }
            }
            return versions
        }
    }
}
