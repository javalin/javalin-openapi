package io.javalin.openapi

import java.io.InputStream
import java.util.function.Supplier
import kotlin.annotation.AnnotationRetention.RUNTIME
import kotlin.annotation.AnnotationTarget.ANNOTATION_CLASS
import kotlin.annotation.AnnotationTarget.CLASS
import kotlin.annotation.AnnotationTarget.FIELD
import kotlin.annotation.AnnotationTarget.FUNCTION
import kotlin.annotation.AnnotationTarget.PROPERTY_GETTER
import kotlin.annotation.AnnotationTarget.PROPERTY_SETTER
import kotlin.reflect.KClass

@Target(CLASS)
@Retention(RUNTIME)
annotation class JsonSchema(
    /**
     * By default, each usage of @JsonSchema annotation results in generated `/json-schemas/{type qualifier}` resource file.
     * If for some reason you need to use @JsonSchema in your OpenAPI specification, you can disable this behaviour.
     */
    val generateResource: Boolean = true,
    /**
     * By default, all non fields are marked as required.
     * You can disable this behaviour for given type using this property
     */
    val requireNonNulls: Boolean = true
)

enum class Composition(val propertyName: String, val type: KClass<*>) {
    ONE_OF("oneOf", OneOf::class),
    ANY_OF("anyOf", AnyOf::class),
    ALL_OF("allOf", AllOf::class)
}

@Target(FUNCTION, PROPERTY_GETTER, PROPERTY_SETTER, FIELD, CLASS)
@Retention(RUNTIME)
annotation class OneOf(
    /** List of associated classes to list */
    vararg val value: KClass<*>,
    /** Define discriminator object */
    val discriminator: Discriminator = Discriminator()
)

@Target(FUNCTION, PROPERTY_GETTER, PROPERTY_SETTER, FIELD, CLASS)
@Retention(RUNTIME)
annotation class AnyOf(
    /** List of associated classes to list */
    vararg val value: KClass<*>,
    /** Define discriminator object */
    val discriminator: Discriminator = Discriminator()
)

@Target(FUNCTION, PROPERTY_GETTER, PROPERTY_SETTER, FIELD, CLASS)
@Retention(RUNTIME)
annotation class AllOf(
    /** List of associated classes to list */
    vararg val value: KClass<*>,
    /** Define discriminator object */
    val discriminator: Discriminator = Discriminator()
)

@Retention(RUNTIME)
annotation class Discriminator(
    val property: DiscriminatorProperty = DiscriminatorProperty(),
    val mapping: Array<MappedClass> = []
)

@Retention(RUNTIME)
annotation class DiscriminatorProperty(
    val name: String = NULL_STRING,
    val type: KClass<*> = NULL_CLASS::class,
    val injectInMappings: Boolean = false
)

@Retention(RUNTIME)
annotation class MappedClass(
    val value: KClass<*>,
    val name: String
)

@Target(CLASS)
@Retention(RUNTIME)
annotation class DiscriminatorMappingName(
    val value: String
)

/** Allows you to add custom properties to your schemes */
@Target(FUNCTION, PROPERTY_GETTER, PROPERTY_SETTER, FIELD, CLASS)
@Retention(RUNTIME)
@Repeatable
annotation class Custom(
    /* Define name of key for custom property */
    val name: String,
    /* Define value of custom property */
    val value: String
)

/** Allows you to create custom annotations for a group of custom properties */
@Target(ANNOTATION_CLASS)
@Retention(RUNTIME)
annotation class CustomAnnotation

/** Represents resource file in `/json-schemes` directory. */
data class JsonSchemaResource(
    /** The name of resource file. */
    val name: String,
    private val content: Supplier<InputStream>
) {

    /** Returns input stream to the associated resource file. */
    fun getContent(): InputStream =
        content.get()

    /** Reads [#getContent] as string */
    fun getContentAsString(): String =
        getContent().bufferedReader().use { it.readText() }

}

class JsonSchemaLoader {

    fun loadGeneratedSchemes(): Set<JsonSchemaResource> =
        loadGeneratedSchemes(JsonSchemaLoader::class.java.classLoader)

    internal fun loadGeneratedSchemes(classLoader: ClassLoader): Set<JsonSchemaResource> {
        val index = classLoader.firstIndex("json-schemes/index") ?: return emptySet()
        return index.entries.mapTo(linkedSetOf()) { name ->
            JsonSchemaResource(name) {
                val resource = classLoader.resourceFrom(index, "json-schemes/$name")
                requireNotNull(resource) { "Missing JSON schema: $name" }.openStream()
            }
        }
    }
}
