package io.javalin.openapi.schema

import io.javalin.openapi.OpenApiLoader
import io.javalin.openapi.experimental.processor.shared.createObjectNode
import io.javalin.openapi.experimental.processor.shared.jsonMapper

class OpenApiDocuments {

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
            val metadata = when {
                origin == null || origin != directory(METADATA) -> null
                else -> classLoader.getResourceAsStream(METADATA)?.use { jsonMapper.readTree(it) }
            }
            val operations = versions.values.flatMapTo(mutableSetOf()) { it.operations() }
            metadata?.path("operations")?.mapTo(operations) { it.asText() }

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
