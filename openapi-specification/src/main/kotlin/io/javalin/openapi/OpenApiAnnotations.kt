/**
 * Internal copy of https://github.com/tipsy/javalin/blob/master/javalin/src/main/java/io/javalin/plugin/openapi/annotations/AnnotationApi.kt file.
 * In the future it might be replaced with a better impl.
 */

package io.javalin.openapi

import io.javalin.openapi.HttpMethod.GET
import io.javalin.openapi.Visibility.PUBLIC
import java.lang.annotation.Repeatable
import java.net.URL
import kotlin.annotation.AnnotationRetention.RUNTIME
import kotlin.annotation.AnnotationTarget.ANNOTATION_CLASS
import kotlin.annotation.AnnotationTarget.CLASS
import kotlin.annotation.AnnotationTarget.FIELD
import kotlin.annotation.AnnotationTarget.FUNCTION
import kotlin.annotation.AnnotationTarget.PROPERTY_GETTER
import kotlin.annotation.AnnotationTarget.PROPERTY_SETTER
import kotlin.reflect.KClass

/**
 * Provide metadata for the generation of the open api documentation to the annotated Handler.
 * Source: [Specification](https://swagger.io/specification/)
 */
@Repeatable(value = OpenApis::class)
@Target(CLASS, FIELD, FUNCTION)
@Retention(RUNTIME)
annotation class OpenApi(
    /** The described path */
    val path: String,
    /** List of methods to describe **/
    val methods: Array<HttpMethod> = [GET],
    /** Schema version **/
    val versions: Array<String> = ["default"],
    /** Ignore the endpoint in the open api documentation */
    val ignore: Boolean = false,
    /** An optional, string summary, intended to apply to all operations in this path. **/
    val summary: String = NULL_STRING,
    /** An optional, string description, intended to apply to all operations in this path. **/
    val description: String = NULL_STRING,
    /**
     * Unique string used to identify the operation.
     * The id MUST be unique among all operations described in the API.
     * The operationId value is case-sensitive.
     *
     * You can also use [OpenApiOperation.AUTO_GENERATE]
     * if you want to generate the operationId automatically using the method name.
     **/
    val operationId: String = NULL_STRING,
    /** Declares this operation to be deprecated. Consumers SHOULD refrain from usage of the declared operation. **/
    val deprecated: Boolean = false,
    /**
     *  A list of tags for API documentation control.
     *  Tags can be used for logical grouping of operations by resources or any other qualifier.
     **/
    val tags: Array<String> = [],
    /** Describes applicable cookies */
    val cookies: Array<OpenApiParam> = [],
    /** Describes applicable headers */
    val headers: Array<OpenApiParam> = [],
    /** Describes applicable path parameters */
    val pathParams: Array<OpenApiParam> = [],
    /** Describes applicable query parameters */
    val queryParams: Array<OpenApiParam> = [],
    /**
     * The request body applicable for this operation.
     * The requestBody is only supported in HTTP methods where the HTTP 1.1 specification RFC7231 has explicitly defined semantics for request bodies.
     * In other cases where the HTTP spec is vague, requestBody SHALL be ignored by consumers.
     */
    val requestBody: OpenApiRequestBody = OpenApiRequestBody([]),
    /** Describes applicable callbacks */
    val callbacks: Array<OpenApiCallback> = [],
    // val composedRequestBody: OpenApiComposedRequestBody = OpenApiComposedRequestBody([]), ?
    /** The list of possible responses as they are returned from executing this operation. */
    val responses: Array<OpenApiResponse> = [],
    /** A declaration of which security mechanisms can be used for this operation. */
    val security: Array<OpenApiSecurity> = [],
)

fun OpenApi.getFormattedPath(): String =
    formatOpenApiPath(path)

fun formatOpenApiPath(path: String): String {
    val normalized = path.replace(Regex("<([^>]+)>")) { "{${it.groupValues[1]}}" }
    return when {
        normalized.startsWith("/") -> normalized
        else -> "/$normalized"
    }
}

/** Utility annotation to aggregate multiple [OpenApi] instances */
@Target(CLASS, FIELD, FUNCTION)
@Retention(RUNTIME)
annotation class OpenApis(
    val value: Array<OpenApi> = []
)

@Target()
@Retention(RUNTIME)
annotation class OpenApiResponse(
    val status: String,
    val content: Array<OpenApiContent> = [],
    val description: String = NULL_STRING,
    val headers: Array<OpenApiParam> = [],
)

@Target()
@Retention(RUNTIME)
annotation class OpenApiParam(
    val name: String,
    val type: KClass<*> = String::class,
    val description: String = NULL_STRING,
    val deprecated: Boolean = false,
    val required: Boolean = false,
    val allowEmptyValue: Boolean = false,
    val example: String = ""
)

@Target()
@Retention(RUNTIME)
annotation class OpenApiRequestBody(
    val content: Array<OpenApiContent>,
    val required: Boolean = false,
    val description: String = NULL_STRING
)

@Target()
@Retention(RUNTIME)
annotation class OpenApiCallback(
    val name: String,
    val url: String,
    val method: HttpMethod,
    val summary: String = NULL_STRING,
    val description: String = NULL_STRING,
    val requestBody: OpenApiRequestBody,
    val responses: Array<OpenApiResponse>
)

data class OpenApiContentData(
    val from: (() -> KClass<*>),
    val mimeType: String?,
    val type: String?,
    val format: String?,
    val properties: List<OpenApiContentProperty>?,
    val additionalProperties: OpenApiAdditionalContent?,
    val example: String?,
    val exampleObjects: List<OpenApiExampleProperty>?,
)

@Target()
@Retention(RUNTIME)
annotation class OpenApiContent(
    val from: KClass<*> = NULL_CLASS::class,
    val mimeType: String = ContentType.AUTODETECT,
    val type: String = NULL_STRING,
    val format: String = NULL_STRING,
    val properties: Array<OpenApiContentProperty> = [],
    val additionalProperties: OpenApiAdditionalContent = OpenApiAdditionalContent(_ignored = true),
    val example: String = NULL_STRING,
    val exampleObjects: Array<OpenApiExampleProperty> = [],
)

fun OpenApiContent.toData(): OpenApiContentData =
    OpenApiContentData(
        from = { from },
        mimeType = mimeType.takeIf { it != ContentType.AUTODETECT },
        type = type.takeIf { it != NULL_STRING },
        format = format.takeIf { it != NULL_STRING },
        properties = properties.takeIf { it.isNotEmpty() }?.toList(),
        additionalProperties = additionalProperties.takeIf { !it._ignored },
        example = example.takeIf { it != NULL_STRING },
        exampleObjects = exampleObjects.takeIf { it.isNotEmpty() }?.toList(),
    )

@Target()
@Retention(RUNTIME)
annotation class OpenApiAdditionalContent(
    val from: KClass<*> = NULL_CLASS::class,
    val type: String = NULL_STRING,
    val format: String = NULL_STRING,
    val properties: Array<OpenApiContentProperty> = [],
    val example: String = NULL_STRING,
    val exampleObjects: Array<OpenApiExampleProperty> = [],
    @Suppress("PropertyName")
    val _ignored: Boolean = false,
)

fun OpenApiAdditionalContent.toData(): OpenApiContentData =
    OpenApiContentData(
        from = { from },
        mimeType = null,
        type = type.takeIf { it != NULL_STRING },
        format = format.takeIf { it != NULL_STRING },
        properties = properties.takeIf { it.isNotEmpty() }?.toList(),
        additionalProperties = null,
        example = example.takeIf { it != NULL_STRING },
        exampleObjects = exampleObjects.takeIf { it.isNotEmpty() }?.toList(),
    )

@Target()
@Retention(RUNTIME)
annotation class OpenApiContentProperty(
    val from: KClass<*> = NULL_CLASS::class,
    val name: String,
    val isArray: Boolean = false,
    val type: String = NULL_STRING,
    val format: String = NULL_STRING
)

@Target()
@Retention(RUNTIME)
annotation class OpenApiSecurity(
    val name: String,
    val scopes: Array<String> = []
)

@Target(FUNCTION, PROPERTY_GETTER, PROPERTY_SETTER, FIELD)
@Retention(RUNTIME)
annotation class OpenApiIgnore

@Target(FUNCTION, PROPERTY_GETTER, PROPERTY_SETTER, FIELD)
@Retention(RUNTIME)
annotation class OpenApiRequired

@Target(CLASS, FUNCTION, PROPERTY_GETTER, PROPERTY_SETTER, FIELD)
@Retention(RUNTIME)
annotation class OpenApiName(
    val value: String
)

enum class OpenApiNamingStrategy {
    DEFAULT,
    SNAKE_CASE,
    KEBAB_CASE
}

@Target(CLASS)
@Retention(RUNTIME)
annotation class OpenApiNaming(
    val value: OpenApiNamingStrategy
)

@Target(FUNCTION, PROPERTY_GETTER, PROPERTY_SETTER, FIELD)
@Retention(RUNTIME)
annotation class OpenApiExample(
    val value: String = NULL_STRING,
    /** For more complex examples, you can use the `raw` field to provide a JSON string that will be parsed as an example. */
    val raw: String = NULL_STRING,
    val objects: Array<OpenApiExampleProperty> = []
)

@Target(ANNOTATION_CLASS)
@Retention(RUNTIME)
annotation class OpenApiExampleProperty(
    val name: String = NULL_STRING,
    val value: String = NULL_STRING,
    /** For more complex examples, you can use the `raw` field to provide a JSON string that will be parsed as an example. */
    val raw: String = NULL_STRING,
    val objects: Array<OpenApiExampleProperty> = []
)

@Target(FUNCTION, PROPERTY_GETTER, PROPERTY_SETTER, FIELD)
@Retention(RUNTIME)
annotation class OpenApiNullable(
    val nullable: Boolean = true
)

@Target(FUNCTION, PROPERTY_GETTER, PROPERTY_SETTER, CLASS, FIELD)
@Retention(RUNTIME)
annotation class OpenApiDescription(
    val value: String
)

enum class Nullability {
    NULLABLE,
    NOT_NULL,
    AUTO
}

@Target(FUNCTION, PROPERTY_GETTER, PROPERTY_SETTER, FIELD)
@Retention(RUNTIME)
annotation class OpenApiNumberValidation(
    val minimum: String = NULL_STRING,
    val exclusiveMinimum: String = NULL_STRING,
    val maximum: String = NULL_STRING,
    val exclusiveMaximum: String = NULL_STRING,
    val multipleOf: String = NULL_STRING
)

@Target(FUNCTION, PROPERTY_GETTER, PROPERTY_SETTER, FIELD)
@Retention(RUNTIME)
annotation class OpenApiStringValidation(
    val minLength: String = NULL_STRING,
    val maxLength: String = NULL_STRING,
    val format: String = NULL_STRING,
    val pattern: String = NULL_STRING
)

@Target(FUNCTION, PROPERTY_GETTER, PROPERTY_SETTER, FIELD)
@Retention(RUNTIME)
annotation class OpenApiArrayValidation(
    val minItems: String = NULL_STRING,
    val maxItems: String = NULL_STRING,
    val uniqueItems: Boolean = false
)

@Target(FUNCTION, PROPERTY_GETTER, PROPERTY_SETTER, FIELD)
@Retention(RUNTIME)
annotation class OpenApiObjectValidation(
    val minProperties: String = NULL_STRING,
    val maxProperties: String = NULL_STRING,
)

@Target(CLASS, FUNCTION, PROPERTY_GETTER, PROPERTY_SETTER, FIELD)
@Retention(RUNTIME)
annotation class OpenApiPropertyType(
    val definedBy: KClass<*>,
    val nullability: Nullability = Nullability.AUTO
)

enum class Visibility(val priority: Int) {
    PUBLIC(4),
    DEFAULT(3),
    PROTECTED(2),
    PRIVATE(1)
}

/** Fields with the specified visibility or higher will be included in the schema */
@Target(CLASS)
@Retention(RUNTIME)
annotation class OpenApiByFields(
    val value: Visibility = PUBLIC,
    /** If true, methods will be ignored */
    val only: Boolean = false,
)

/** Null class because annotations do not support null values */
@Suppress("ClassName")
class NULL_CLASS

/** Null string because annotations do not support null values */
const val NULL_STRING = "-- This string represents a null value and shouldn't be used --"

object OpenApiOperation {
    /** Value to use for auto-generate operationId */
    const val AUTO_GENERATE = "-- Auto-generate operationId on the fly. If you see this message you are either inspecting via debugger or something went wrong --"
}

object ContentType {
    const val JSON = "application/json"
    const val HTML = "text/html"
    const val FORM_DATA_URL_ENCODED = "application/x-www-form-urlencoded"
    const val FORM_DATA_MULTIPART = "multipart/form-data"
    const val AUTODETECT = "AUTODETECT - Will be replaced later"
}

enum class HttpMethod {
    POST,
    GET,
    PUT,
    PATCH,
    DELETE,
    HEAD,
    OPTIONS,
    TRACE;
}

class OpenApiLoader @JvmOverloads constructor(
    private val classLoader: ClassLoader = OpenApiLoader::class.java.classLoader
) {

    fun loadOpenApiSchemes(): Map<String, String> =
        loadOpenApiSchemesWithMetadata(null)

    fun loadOpenApiSchemesWithMetadata(onMetadata: ((json: String, selected: Boolean) -> Unit)?): Map<String, String> {
        val index = classLoader.firstIndex("openapi-plugin/.index")
            ?: return mapOf("default" to (loadVersion("default") ?: "{}"))

        if (onMetadata != null) {
            val owners = classLoader.resourcesInOrder("openapi-plugin/.index").map { it.directory }.toSet()
            for (resource in classLoader.resourcesInOrder("openapi-plugin/.metadata")) {
                if (resource.directory in owners) {
                    onMetadata(resource.readText(), resource.directory == index.directory)
                }
            }
        }

        return index.entries.versions().associateWith { version ->
            classLoader.resourceFrom(index, "openapi-plugin/openapi-$version.json")?.readText() ?: "{}"
        }
    }

    fun loadVersions(): Set<String> =
        classLoader.firstIndex("openapi-plugin/.index")?.entries.orEmpty().versions()

    fun loadVersion(version: String): String? =
        findVersion(version)?.readText()

    private fun Set<String>.versions(): Set<String> =
        mapTo(linkedSetOf()) { it.removePrefix("openapi-").removeSuffix(".json") }

    private fun findVersion(version: String): URL? {
        val indexes =
            classLoader
                .resourcesInOrder("openapi-plugin/.index")
                .associateBy { it.directory }

        return classLoader
            .resourcesInOrder("openapi-plugin/openapi-$version.json")
            .firstOrNull { resource ->
                val index = indexes[resource.directory]
                index == null || version in index.indexEntries().versions()
            }
    }
}

private fun ClassLoader.resourcesInOrder(path: String): Sequence<URL> =
    sequence {
        getResource(path)?.let { yield(it) }
        yieldAll(getResources(path).asSequence())
    }.distinctBy { it.toExternalForm() }

private val URL.directory: String
    get() = toExternalForm().substringBeforeLast('/')

internal class ResourceIndex(val directory: String, val entries: Set<String>)

internal fun ClassLoader.firstIndex(path: String): ResourceIndex? =
    resourcesInOrder(path)
        .map { ResourceIndex(directory = it.directory, entries = it.indexEntries()) }
        .firstOrNull { it.entries.isNotEmpty() }

internal fun ClassLoader.resourceFrom(index: ResourceIndex, path: String): URL? =
    resourcesInOrder(path).firstOrNull { it.directory == index.directory }

private fun URL.indexEntries(): Set<String> =
    openStream().bufferedReader().useLines { lines ->
        lines.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }
