package io.javalin.openapi.experimental

import io.javalin.introspection.AnnotationSet
import io.javalin.introspection.CompileTimeIntrospector
import io.javalin.introspection.EnumConstant
import io.javalin.introspection.PropertyProjection
import io.javalin.introspection.TypeIntrospector
import io.javalin.openapi.DiscriminatorMappingName
import io.javalin.openapi.OpenApiName
import io.javalin.openapi.experimental.defaults.createDefaultEmbeddedTypeProcessors
import io.javalin.openapi.experimental.defaults.createDefaultSimpleTypeMappings
import io.javalin.openapi.experimental.processor.generators.ResultScheme
import io.javalin.openapi.experimental.processor.generators.TypeSchemaGenerator
import io.javalin.introspection.ClassDefinition as RawType

abstract class SchemaGenerationContext(
    val simpleTypeMappings: Map<String, SimpleType> = createDefaultSimpleTypeMappings(),
) {

    protected abstract val introspector: TypeIntrospector

    val typeSchemaGenerator: TypeSchemaGenerator = TypeSchemaGenerator(this)
    open val embeddedTypeProcessors: List<EmbeddedTypeProcessor> = createDefaultEmbeddedTypeProcessors()

    fun introspect(nativeType: Any): OpenApiType =
        toOpenApiType(introspector.introspect(nativeType))

    fun componentSchema(type: OpenApiType): ResultScheme =
        typeSchemaGenerator.createTypeSchema(type)

    fun inlineSchema(nativeType: Any): ResultScheme =
        typeSchemaGenerator.createEmbeddedTypeDescription(introspect(nativeType))

    fun toOpenApiType(raw: RawType): OpenApiType {
        val customName = raw.customName()
        return OpenApiType(
            simpleName = customName ?: raw.simpleName,
            fullName = raw.schemaName(customName),
            generics = raw.generics.map { toOpenApiType(it) },
            structureType = StructureType.valueOf(raw.structureType.name),
            definition = raw,
        )
    }

    fun isEnum(type: OpenApiType): Boolean =
        type.raw.isEnum()

    fun annotationsOf(type: OpenApiType): AnnotationSet =
        type.raw.getAnnotations()

    open fun propertiesOf(type: OpenApiType): List<PropertyProjection> =
        type.raw.getProperties()

    fun enumConstantsOf(type: OpenApiType): List<EnumConstant> =
        type.raw.getEnumConstants()

    open fun acceptsProperty(type: OpenApiType, property: PropertyProjection): Boolean =
        true

    open fun reportWarning(message: String, source: AnnotationSet? = null) {}

    open fun reportError(message: String, source: AnnotationSet?) {
        error(message)
    }

    open fun reportDebug(message: String) {}

    fun discriminatorSubtypes(type: OpenApiType): List<Pair<String, OpenApiType>> {
        val scanner = introspector as? CompileTimeIntrospector ?: return emptyList()
        val subtypes = scanner.typesAnnotatedWith(DiscriminatorMappingName::class.java, assignableTo = type.raw)
        return subtypes.mapNotNull { subtype ->
            subtype
                .getAnnotations()
                .find(DiscriminatorMappingName::class.java)
                ?.get("value")
                ?.asString()
                ?.let { name -> name to toOpenApiType(subtype) }
        }
    }
}

private val OpenApiType.raw: RawType
    get() = requireNotNull(definition)

private fun RawType.customName(): String? =
    getAnnotations().find(OpenApiName::class.java)?.get("value")?.asString()

internal fun RawType.schemaName(customName: String? = customName()): String {
    val packageName = fullName.substringBeforeLast('.', "")
    return when {
        customName == null -> fullName
        packageName.isEmpty() -> customName
        else -> "$packageName.$customName"
    }
}
