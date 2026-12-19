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

abstract class IntrospectorSchemaContext(
    override val simpleTypeMappings: Map<String, SimpleType> = createDefaultSimpleTypeMappings(),
) : SchemaGenerationContext {

    protected abstract val introspector: TypeIntrospector

    override val typeSchemaGenerator: TypeSchemaGenerator = TypeSchemaGenerator(this)
    override val embeddedTypeProcessors: List<EmbeddedTypeProcessor> = createDefaultEmbeddedTypeProcessors()

    fun introspect(nativeType: Any): OpenApiType =
        toOpenApiType(introspector.introspect(nativeType))

    fun componentSchema(type: OpenApiType): ResultScheme =
        typeSchemaGenerator.createTypeSchema(type)

    fun inlineSchema(nativeType: Any): ResultScheme =
        typeSchemaGenerator.createEmbeddedTypeDescription(introspect(nativeType))

    override fun toOpenApiType(raw: RawType): OpenApiType {
        val customName = raw.customName()
        return OpenApiType(
            simpleName = customName ?: raw.simpleName,
            fullName = raw.schemaName(customName),
            generics = raw.generics.map { toOpenApiType(it) },
            structureType = StructureType.valueOf(raw.structureType.name),
            definition = raw,
        )
    }

    override fun isEnum(type: OpenApiType): Boolean =
        type.raw.isEnum()

    override fun annotationsOf(type: OpenApiType): AnnotationSet =
        type.raw.getAnnotations()

    override fun propertiesOf(type: OpenApiType): List<PropertyProjection> =
        type.raw.getProperties()

    override fun enumConstantsOf(type: OpenApiType): List<EnumConstant> =
        type.raw.getEnumConstants()

    override fun discriminatorSubtypes(type: OpenApiType): List<Pair<String, OpenApiType>> {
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
