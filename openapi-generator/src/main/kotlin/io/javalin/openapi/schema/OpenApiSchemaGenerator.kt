package io.javalin.openapi.schema

import io.javalin.introspection.AnnotationSet
import io.javalin.introspection.ClassDefinition
import io.javalin.openapi.JsonSchema
import io.javalin.openapi.OpenApi
import io.javalin.openapi.NULL_STRING
import io.javalin.openapi.OpenApiStatus
import io.javalin.openapi.OpenApiOperation.AUTO_GENERATE
import io.javalin.openapi.experimental.OpenApiType
import io.javalin.openapi.experimental.SchemaGenerationContext
import io.javalin.openapi.experimental.processor.generators.ExampleGenerator.toJson
import io.javalin.openapi.experimental.processor.generators.ResultScheme

private const val INVALID_FILE_NAME_CHARS = "/\\%?#[]<>\"|{}^`"
private val PATH_PARAMETER = Regex("[{]([^}]+)}")

class OpenApiSchemaGenerator(
    private val context: SchemaGenerationContext,
    private val title: String,
    private val version: String,
) {

    private fun decode(routes: List<AnnotationSet>): List<OpenApiRouteDefinition> =
        routes.flatMap { annotations ->
            annotations.findAll(OpenApi::class.java).map { annotation ->
                OpenApiRouteDefinition.from(annotation.values).also { it.source = annotations }
            }
        }

    fun generateJsonSchema(
        name: String,
        annotations: AnnotationSet,
        documents: OpenApiDocuments,
        resolve: () -> OpenApiType,
    ) {
        val annotation = annotations.find(JsonSchema::class.java) ?: return
        if (annotation["generateResource"].asBoolean() == false) return

        val schema = context.typeSchemaGenerator.createTypeSchema(type = resolve(), inlineRefs = true)
        documents.addJsonSchema(name = name, content = schema.toJsonSchemaString())
    }

    fun generateVersionedSchemas(
        routes: List<AnnotationSet>,
        documents: OpenApiDocuments,
    ) {
        val byVersion = linkedMapOf<String, MutableSet<OpenApiRouteDefinition>>()
        for (route in decode(routes)) {
            route.methods.mapTo(documents.operations) { method -> "${method.lowercase()} ${route.formattedPath}" }
            for (version in route.versions) {
                byVersion.getOrPut(version) { linkedSetOf() }.add(route)
            }
        }

        for ((version, definitions) in byVersion) {
            val key = version.replace(" ", "-")
            if (key.any { it.isISOControl() || it in INVALID_FILE_NAME_CHARS }) {
                context.reportError("Invalid OpenAPI version '$version' for a document filename", definitions.first().source)
                continue
            }
            val previous = documents.versionNames.putIfAbsent(key, version)
            if (previous != null && previous != version) {
                context.reportError("OpenAPI versions '$previous' and '$version' share the filename openapi-$key.json", definitions.first().source)
                continue
            }
            documents.versions.getOrPut(key, ::newDocument).addRoutes(definitions)
        }
    }

    private var currentRoute: AnnotationSet? = null

    private fun newDocument(): OpenApiSchemaBuilder =
        OpenApiSchemaBuilder()
            .openApiVersion("3.1.0")
            .info { it.title(title).version(version) }

    private fun OpenApiSchemaBuilder.addRoutes(routes: Collection<OpenApiRouteDefinition>) {
        val templates = mutableMapOf<String, String>()
        for (route in routes.sortedBy { it.formattedPath }) {
            if (route.ignore) {
                continue
            }

            val template = route.formattedPath.replace(PATH_PARAMETER, "{}")
            val previous = templates.putIfAbsent(template, route.formattedPath)
            if (previous != null && previous != route.formattedPath) {
                context.reportError("Conflicting path parameter names: $previous and ${route.formattedPath}", route.source)
                continue
            }
            this@OpenApiSchemaGenerator.currentRoute = route.source
            val pathBuilder = path(route.formattedPath)

            for (method in route.methods.sorted()) {
                pathBuilder.operation(method.lowercase()) {
                    tags(route.tags)
                    summary(route.summary)
                    description(route.description)
                    operationId(generateOperationId(method, route).takeIf { it != NULL_STRING })

                    buildParameters(route)
                    requestBody { buildRequestBody(route.requestBody) }
                    responses { buildResponses(route.responses) }
                    buildCallbacks(route.callbacks)

                    if (route.deprecated) {
                        deprecated(true)
                    }

                    val securities = route.security
                    if (securities.isNotEmpty()) {
                        security {
                            for (security in securities.sortedBy { it.name }) {
                                securityRequirement(security.name, *security.scopes.toTypedArray())
                            }
                        }
                    }
                }
            }
        }

        this@OpenApiSchemaGenerator.currentRoute = null
        resolveComponentReferences { type -> context.typeSchemaGenerator.createTypeSchema(type) }
    }

    private fun OperationBuilder.buildParameters(route: OpenApiRouteDefinition) {
        parameters {
            val parametersByLocation = linkedMapOf(
                In.COOKIE to route.cookies,
                In.HEADER to route.headers,
                In.PATH to route.pathParameters,
                In.QUERY to route.queryParameters,
            )

            parametersByLocation.forEach { (location, parameters) ->
                parameters.forEach { parameter ->
                    parameter(
                        name = parameter.name,
                        location = location.identifier,
                        schema = createTypeDescriptionWithReferences(parameter.type),
                        description = parameter.description,
                        required = parameter.required,
                        deprecated = parameter.deprecated,
                        allowEmptyValue = parameter.allowEmptyValue,
                        example = parameter.example,
                    )
                }
            }

            PATH_PARAMETER.findAll(route.formattedPath).forEach { ensurePathParameter(it.groupValues[1]) }
        }
    }

    private fun RequestBodyBuilder.buildRequestBody(requestBody: OpenApiRequestBodyDefinition?) {
        if (requestBody == null) {
            return
        }
        description(requestBody.description)
        content { addResolvedContent(requestBody.content) }
        if (requestBody.required) {
            required(true)
        }
    }

    private fun ResponsesBuilder.buildResponses(responses: List<OpenApiResponseDefinition>) {
        for (response in responses.sortedBy { it.status }) {
            response(response.status) {
                description(descriptionOf(response))
                content { addResolvedContent(response.content) }
                headers {
                    response.headers.forEach { header ->
                        header(
                            name = header.name,
                            schema = createTypeDescriptionWithReferences(header.type),
                            description = header.description,
                            required = header.required,
                            deprecated = header.deprecated,
                            example = header.example,
                        )
                    }
                }
            }
        }
    }

    private fun OperationBuilder.buildCallbacks(callbacks: List<OpenApiCallbackDefinition>) {
        if (callbacks.isEmpty()) {
            return
        }

        callbacks {
            callbacks.forEach { callback ->
                callback(
                    name = callback.name,
                    url = callback.url,
                    method = callback.method.lowercase(),
                ) {
                    summary(callback.summary)
                    description(callback.description)
                    requestBody { buildRequestBody(callback.requestBody) }
                    responses { buildResponses(callback.responses) }
                }
            }
        }
    }

    private fun ContentBuilder.addResolvedContent(contents: List<OpenApiContentDefinition>) {
        contents
            .mapNotNull(::resolveMediaType)
            .toMap(sortedMapOf())
            .forEach { (mimeType, configure) -> mediaType(mimeType, configure) }
    }

    enum class In(val identifier: String) {
        QUERY("query"),
        HEADER("header"),
        PATH("path"),
        COOKIE("cookie"),
    }

    private fun generateOperationId(method: String, route: OpenApiRouteDefinition): String {
        if (route.operationId != AUTO_GENERATE) {
            return route.operationId
        }

        val path = route.formattedPath.split('/').joinToString(separator = "") { segment ->
            val parameter = PATH_PARAMETER.matchEntire(segment)
            val name = parameter?.groupValues?.get(1) ?: segment
            val capitalized =
                name
                    .split('-')
                    .joinToString(separator = "") { it.replaceFirstChar(Char::titlecase) }
            when {
                parameter != null -> "By$capitalized"
                else -> capitalized
            }
        }
        return method.lowercase() + path
    }

    private fun resolveMediaType(content: OpenApiContentDefinition): Pair<String, MediaTypeBuilder.() -> Unit>? {
        val source = content.from
        var type = content.type
        var mimeType = content.mimeType

        if (mimeType == null) {
            when {
                source == null -> {
                    mimeType = type
                    type = null
                }
                else -> mimeType = detectContentType(source)
            }
        }

        if (mimeType == null) {
            context.reportWarning("OpenApi generator cannot find matching mime type defined. Specify mimeType or from.", currentRoute)
            return null
        }

        val resolvedType = type
        val format = content.format
        val properties = content.properties.takeIf { it.isNotEmpty() }
        val additionalProperties = content.additionalProperties

        val configure: MediaTypeBuilder.() -> Unit = {
            when {
                properties == null && additionalProperties == null && source != null ->
                    schema(createTypeDescriptionWithReferences(source))

                properties == null && additionalProperties == null ->
                    schema {
                        resolvedType?.let { type(it) }
                        format?.let { format(it) }
                    }

                else -> objectSchema {
                    properties?.let { buildProperties(it) }
                    additionalProperties?.let { buildAdditionalProperties(it) }
                }
            }

            applyExample(content)
        }

        return mimeType to configure
    }

    private fun ExampleHolder.applyExample(content: OpenApiContentDefinition) {
        content.example?.let { example(it) }
        if (content.exampleObjects.isNotEmpty()) {
            exampleJson(content.exampleObjects.toJson())
        }
    }

    private fun ObjectSchemaBuilder.buildProperties(properties: List<OpenApiContentPropertyDefinition>) {
        for (property in properties) {
            val source = property.from
            if (source == null && property.type == null) {
                context.reportError("OpenApiContentProperty '${property.name}' requires type or from", currentRoute)
                continue
            }

            when {
                property.isArray && source != null ->
                    arrayProperty(property.name, createTypeDescriptionWithReferences(source))
                property.isArray ->
                    arrayProperty(property.name, requireNotNull(property.type), property.format)
                source != null ->
                    property(property.name, createTypeDescriptionWithReferences(source))
                else ->
                    property(property.name, requireNotNull(property.type), property.format)
            }
        }
    }

    private fun ObjectSchemaBuilder.buildAdditionalProperties(additionalProperties: OpenApiContentDefinition) {
        val source = additionalProperties.from

        when {
            source != null -> additionalProperties(createTypeDescriptionWithReferences(source))
            else -> additionalProperties(additionalProperties.type, additionalProperties.format)
        }

        applyExample(additionalProperties)
    }

    private fun detectContentType(from: ClassDefinition): String =
        when (from.fullName) {
            "byte[]", "java.lang.Byte[]", "java.io.File", "java.io.InputStream" -> "application/octet-stream"
            "java.lang.String" -> "text/plain"
            else -> "application/json"
        }

    private fun createTypeDescriptionWithReferences(from: ClassDefinition): ResultScheme {
        val model: OpenApiType = context.toOpenApiType(from)
        return context.typeSchemaGenerator.createEmbeddedTypeDescription(model)
    }

    private fun descriptionOf(response: OpenApiResponseDefinition): String =
        response.description
            ?: OpenApiStatus.reasonPhrase(response.status)
            ?: ""

}
