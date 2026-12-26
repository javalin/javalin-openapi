package io.javalin.openapi.experimental.processor.generators

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import io.javalin.introspection.Accessor
import io.javalin.introspection.AnnotationProjection
import io.javalin.introspection.AnnotationSet
import io.javalin.introspection.AnnotationValue
import io.javalin.introspection.ClassDefinition as RawType
import io.javalin.introspection.MemberVisibility
import io.javalin.introspection.PropertyProjection
import io.javalin.openapi.*
import io.javalin.openapi.experimental.*
import io.javalin.openapi.experimental.processor.generators.ExampleGenerator.toJson
import io.javalin.openapi.experimental.processor.shared.*

class TypeSchemaGenerator(val context: SchemaGenerationContext) {

    private val activeTypes = mutableMapOf<OpenApiType, ObjectNode>()
    private var nextInlineAnchor = 0

    private fun OpenApiType.definedBy(annotations: AnnotationSet): OpenApiType? {
        val explicit = annotations.find(OpenApiPropertyType::class.java)?.get("definedBy")?.asClassDefinition()
        if (explicit != null) return context.toOpenApiType(explicit)
        if (fullName in context.simpleTypeMappings || !annotations.contains(JvmInline::class.java)) return null

        val underlying = context.propertiesOf(this).firstOrNull { it.accessor == Accessor.FIELD } ?: return null
        return context.toOpenApiType(underlying.type)
    }

    fun createTypeSchema(
        type: OpenApiType,
        inlineRefs: Boolean = false,
        requireNonNullsByDefault: Boolean = true,
    ): ResultScheme {
        if (inlineRefs) {
            if (activeTypes.isEmpty()) {
                this.nextInlineAnchor = 0
            }
            activeTypes[type]?.let { activeSchema ->
                val anchor = activeSchema.get($$"$anchor")?.asText()
                    ?: "javalin-${this.nextInlineAnchor++}".also { activeSchema.put($$"$anchor", it) }
                return ResultScheme(
                    json = createObjectNode().put($$"$ref", "#$anchor"),
                    references = emptySet(),
                )
            }
        }

        if (type.structureType != StructureType.DEFAULT || type.fullName in context.simpleTypeMappings) {
            return createEmbeddedTypeDescription(
                type = type,
                inlineRefs = inlineRefs,
                requiresNonNulls = requireNonNullsByDefault,
            )
        }

        context.reportDebug("OpenApi | Generating schema for ${type.fullName}")

        val annotations = context.annotationsOf(type)
        val isEnum = context.isEnum(type)
        val definedBy = type.definedBy(annotations)

        if (definedBy != null && !isEnum) {
            return createTypeSchema(
                type = definedBy,
                inlineRefs = inlineRefs,
                requireNonNullsByDefault = requireNonNullsByDefault,
            )
        }

        val schema = createObjectNode()
        val references = mutableSetOf<OpenApiType>()
        val composition = findCompositionInElement(context, annotations)

        activeTypes[type] = schema

        try {
            when {
                composition != null -> {
                    schema.createComposition(
                        context = context,
                        type = type,
                        propertyComposition = composition,
                        references = references,
                        inlineRefs = inlineRefs,
                        requiresNonNulls = requireNonNullsByDefault,
                    )
                }
                isEnum -> {
                    val enumType = definedBy
                        ?.let { context.simpleTypeMappings[it.fullName] }

                    val namingStrategy = annotations.namingStrategy()
                    val values = createArrayNode()
                    val descriptions = createArrayNode()

                    for (constant in context.enumConstantsOf(type)) {
                        val customName = constant.annotations.find(OpenApiName::class.java)?.get("value")?.asString()
                        val description = constant.annotations.find(OpenApiDescription::class.java)?.get("value")?.asString()
                        val name = when {
                            customName != null -> customName
                            namingStrategy != null -> translatePropertyName(namingStrategy, constant.name)
                            else -> constant.name
                        }

                        when {
                            enumType != null && enumType.type != "string" -> values.add(jsonMapper.readTree(name))
                            else -> values.add(name)
                        }
                        descriptions.add(description ?: "")
                    }

                    schema.put("type", enumType?.type ?: "string")
                    enumType?.format?.also { schema.put("format", it) }
                    schema.set<JsonNode>("enum", values)

                    if (descriptions.any { it.isTextual && it.asText().isNotEmpty() }) {
                        schema.set<JsonNode>("x-enum-descriptions", descriptions)
                    }

                    schema.addExtra(annotations.findExtra())
                }
                else -> {
                    schema.put("type", "object")

                    schema.addExtra(annotations.findExtra())

                    val properties = schema.putObject("properties")
                    val required = createArrayNode()
                    val requireNonNulls =
                        annotations
                            .find(JsonSchema::class.java)
                            ?.get("requireNonNulls")
                            ?.asBoolean()
                            ?: requireNonNullsByDefault

                    for (property in context.findAllProperties(type, requireNonNulls)) {
                        val result = createEmbeddedTypeDescription(
                            type = property.type,
                            inlineRefs = inlineRefs,
                            requiresNonNulls = requireNonNulls,
                            composition = property.composition,
                            extra = property.extra,
                            nullable = property.nullable,
                        )
                        properties.set<JsonNode>(property.name, result.json)
                        if (property.required) {
                            required.add(property.name)
                        }
                        result.references.forEach { references.addReference(it) }
                    }

                    if (!required.isEmpty) {
                        schema.set<JsonNode>("required", required)
                    }
                }
            }
        } finally {
            activeTypes.remove(type)
        }

        return ResultScheme(json = schema, references = references)
    }

    fun createEmbeddedTypeDescription(
        type: OpenApiType,
        inlineRefs: Boolean = false,
        requiresNonNulls: Boolean = true,
        composition: PropertyComposition? = null,
        extra: Map<String, Any?> = emptyMap(),
        nullable: Boolean = false,
    ): ResultScheme {
        val definedBy = type.definedBy(context.annotationsOf(type))

        if (definedBy != null && !context.isEnum(type)) {
            return createEmbeddedTypeDescription(
                type = definedBy,
                inlineRefs = inlineRefs,
                requiresNonNulls = requiresNonNulls,
                composition = composition,
                extra = extra,
                nullable = nullable,
            )
        }

        val scheme = createObjectNode()
        val references = mutableSetOf<OpenApiType>()

        val processorContext = EmbeddedTypeProcessorContext(
            parentContext = context,
            scheme = scheme,
            references = references,
            type = type,
            inlineRefs = inlineRefs,
            requiresNonNulls = requiresNonNulls,
            composition = composition,
            extra = extra,
        )
        val container = type.structureType != StructureType.DEFAULT
        if (container) activeTypes[type] = scheme
        val handled = try {
            context.embeddedTypeProcessors.any { it.process(processorContext) }
        } finally {
            if (container) activeTypes.remove(type)
        }

        if (!handled) {
            if (type.fullName == "java.util.Optional" && type.generics.size == 1) {
                return createEmbeddedTypeDescription(
                    type = type.generics.first(),
                    inlineRefs = inlineRefs,
                    requiresNonNulls = requiresNonNulls,
                    composition = composition,
                    extra = extra,
                    nullable = true,
                )
            }

            addType(
                scheme = scheme,
                type = type,
                inlineRefs = inlineRefs,
                references = references,
                requiresNonNulls = requiresNonNulls,
            )
        }

        scheme.addExtra(extra)

        if (nullable && scheme.has($$"$anchor")) {
            val alternatives = createArrayNode().add(scheme).add(createObjectNode().put("type", "null"))
            val wrapper = createObjectNode().set<ObjectNode>("anyOf", alternatives)
            return ResultScheme(json = wrapper, references = references)
        }

        if (nullable) {
            val currentType = scheme.get("type")?.takeIf { it.isTextual }?.asText()
            val currentRef = scheme.get($$"$ref")?.asText()
            val compositionKey = listOf("oneOf", "anyOf", "allOf").firstOrNull { scheme.has(it) }
            when {
                currentType != null -> {
                    scheme.remove("type")
                    scheme.set<JsonNode>("type", createArrayNode().add(currentType).add("null"))
                    (scheme.get("enum") as? ArrayNode)?.addNull()
                    (scheme.get("x-enum-descriptions") as? ArrayNode)?.add("")
                }
                currentRef != null -> {
                    scheme.remove($$"$ref")
                    val anyOf = createArrayNode()
                    anyOf.add(createObjectNode().put($$"$ref", currentRef))
                    anyOf.add(createObjectNode().put("type", "null"))
                    scheme.set("anyOf", anyOf)
                }
                compositionKey == "allOf" -> {
                    val allOfArray = scheme.remove("allOf")
                    val discriminator = scheme.remove("discriminator")
                    val inner = createObjectNode()
                    inner.set<JsonNode>("allOf", allOfArray)
                    if (discriminator != null) inner.set<JsonNode>("discriminator", discriminator)
                    val anyOf = createArrayNode()
                    anyOf.add(inner)
                    anyOf.add(createObjectNode().put("type", "null"))
                    scheme.set("anyOf", anyOf)
                }
                compositionKey != null -> {
                    (scheme.get(compositionKey) as? ArrayNode)?.add(createObjectNode().put("type", "null"))
                }
            }
        }

        return ResultScheme(json = scheme, references = references)
    }

    fun addType(
        scheme: ObjectNode,
        type: OpenApiType,
        inlineRefs: Boolean,
        references: MutableSet<OpenApiType>,
        requiresNonNulls: Boolean,
    ) {
        val simpleType = context.simpleTypeMappings[type.fullName]
        val target = activeTypes.keys.firstOrNull { parent ->
            when (parent.structureType) {
                StructureType.DEFAULT -> type.expands(parent)
                else -> type.fullName == parent.fullName
            }
        } ?: type
        when {
            simpleType != null -> {
                scheme.put("type", simpleType.type)
                simpleType.format?.let { scheme.put("format", it) }
            }
            inlineRefs -> {
                val (schema, nestedReferences) = createTypeSchema(
                    type = target,
                    inlineRefs = true,
                    requireNonNullsByDefault = requiresNonNulls,
                )
                scheme.setAll<ObjectNode>(schema)
                nestedReferences.forEach { references.addReference(it) }
            }
            else -> {
                references.addReference(target)
                scheme.put($$"$ref", "#/components/schemas/${target.componentName}")
            }
        }
    }

}

internal fun SchemaGenerationContext.findAllProperties(type: OpenApiType, requireNonNulls: Boolean): Collection<Property> {
    val annotations = annotationsOf(type)
    val byFields = annotations.find(OpenApiByFields::class.java)
    val byFieldsOnly = byFields?.get("only")?.asBoolean() == true
    val byFieldsVisibility = byFields?.get("value")?.asString()?.let { Visibility.valueOf(it) }
    val namingStrategy = annotations.namingStrategy()

    val members =
        propertiesOf(type)
            .filter { property ->
                when {
                    property.transient || !acceptsProperty(type, property) -> false
                    property.accessor == Accessor.FIELD && byFields == null -> false
                    property.accessor == Accessor.GETTER && byFieldsOnly -> false
                    byFieldsVisibility == null -> true
                    else -> byFieldsVisibility.priority <= property.visibility.toOpenApi().priority
                }
            }
            .groupBy { it.name }

    val readers = members.values.flatMap { candidates ->
        val getters = candidates.filterNot { it.accessor == Accessor.FIELD }
        getters.ifEmpty { candidates.take(1) }
    }

    val declaredProperties = readers.mapNotNull { property ->
        val name = property.name
        val field = members.getValue(name).firstOrNull { it.accessor == Accessor.FIELD }
        val metadata = when {
            field != null && property.accessor == Accessor.GETTER ->
                PropertyAnnotations(getter = property.annotations, field = field.annotations)
            else -> property.annotations
        }

        if (metadata.contains(OpenApiIgnore::class.java)) return@mapNotNull null

        val customName = metadata.find(OpenApiName::class.java)?.get("value")?.asString()
        val finalName = when {
            customName != null -> customName
            namingStrategy != null -> translatePropertyName(namingStrategy, name)
            else -> name
        }
        val propertyType = metadata.find(OpenApiPropertyType::class.java)
        val nullability = propertyType?.get("nullability")?.asString()
        val redirect = propertyType?.get("definedBy")?.asClassDefinition()

        val isNotNull = when {
            nullability == Nullability.NOT_NULL.name -> true
            nullability == Nullability.NULLABLE.name -> false
            metadata.contains("NotNull") -> true
            redirect?.primitiveName != null -> true
            redirect != null && property.type.primitiveName != null -> false
            else -> property.nullable == false
        }
        val required = when {
            metadata.contains(OpenApiRequired::class.java) -> true
            !requireNonNulls -> false
            else -> isNotNull || type.extra.any { it.name == finalName }
        }

        val explicitNullable = metadata.find(OpenApiNullable::class.java)?.get("nullable")?.asBoolean()
        val isExplicitlyNullable = when {
            explicitNullable != null -> explicitNullable
            nullability == Nullability.NULLABLE.name -> true
            nullability == Nullability.NOT_NULL.name -> false
            else -> property.nullable == true || metadata.contains("Nullable")
        }

        Property(
            name = finalName,
            type = toOpenApiType(redirect ?: property.type),
            composition = findCompositionInElement(this, metadata),
            required = required,
            nullable = isExplicitlyNullable,
            extra = metadata.findExtra(),
        )
    }

    val customProperties =
        type
            .extra
            .map { extraProperty ->
                Property(
                    name = extraProperty.name,
                    type = extraProperty.type,
                    required = requireNonNulls,
                )
            }
    val properties = (declaredProperties + customProperties).distinctBy { it.name }

    reportDebug("OpenApi | Resolved ${properties.size} properties for ${type.fullName}: ${properties.joinToString { it.name }}")

    return properties
}

private class PropertyAnnotations(private val getter: AnnotationSet, private val field: AnnotationSet) : AnnotationSet {
    override fun find(type: Class<out Annotation>): AnnotationProjection? =
        getter.find(type) ?: field.find(type)

    override fun contains(simpleName: String): Boolean =
        getter.contains(simpleName) || field.contains(simpleName)

    override fun findAll(type: Class<out Annotation>): List<AnnotationProjection> =
        field.findAll(type) + getter.findAll(type)

    override fun all(): List<AnnotationProjection> =
        field.all() + getter.all()
}

private fun AnnotationSet.namingStrategy(): OpenApiNamingStrategy? =
    (find(OpenApiNaming::class.java)?.get("value")?.asString())?.let { OpenApiNamingStrategy.valueOf(it) }

private fun AnnotationSet.findExtra(): Map<String, Any?> {
    val extra = mutableMapOf<String, Any?>(
        "description" to find(OpenApiDescription::class.java)?.get("value")?.asString()
    )

    find(OpenApiExample::class.java)?.also { example ->
        val value = example["value"].notNullString()
        val raw = example["raw"].notNullString()
        val objects = example["objects"].asList().filterIsInstance<Map<String, Any?>>()
        when {
            value != null -> extra["example"] = value
            raw != null -> extra["example"] = jsonMapper.readTree(raw)
            objects.isNotEmpty() -> extra["example"] = objects.map { it.toExampleProperty() }.toJson()
        }
    }

    find(OpenApiNumberValidation::class.java)?.also { validation ->
        extra["minimum"] = validation["minimum"].notNullString()?.toBigDecimal()
        extra["maximum"] = validation["maximum"].notNullString()?.toBigDecimal()
        extra["exclusiveMinimum"] = validation["exclusiveMinimum"].notNullString()?.toBigDecimal()
        extra["exclusiveMaximum"] = validation["exclusiveMaximum"].notNullString()?.toBigDecimal()
        extra["multipleOf"] = validation["multipleOf"].notNullString()?.toBigDecimal()
    }

    find(OpenApiStringValidation::class.java)?.also { validation ->
        extra["minLength"] = validation["minLength"].notNullString()?.toInt()
        extra["maxLength"] = validation["maxLength"].notNullString()?.toInt()
        extra["format"] = validation["format"].notNullString()
        extra["pattern"] = validation["pattern"].notNullString()
    }

    find(OpenApiArrayValidation::class.java)?.also { validation ->
        extra["minItems"] = validation["minItems"].notNullString()?.toInt()
        extra["maxItems"] = validation["maxItems"].notNullString()?.toInt()
        extra["uniqueItems"] = validation["uniqueItems"].asBoolean()?.takeIf { unique -> unique }
    }

    find(OpenApiObjectValidation::class.java)?.also { validation ->
        extra["minProperties"] = validation["minProperties"].notNullString()?.toInt()
        extra["maxProperties"] = validation["maxProperties"].notNullString()?.toInt()
    }

    findAll(Custom::class.java).forEach { custom ->
        extra[requireNotNull(custom.get("name").asString())] = custom.get("value").raw()
    }

    all()
        .filter { it.metadata.contains(CustomAnnotation::class.java) }
        .flatMap { it.values.entries }
        .forEach { (name, value) -> extra[name] = customAnnotationValue(value) }

    return extra
}

private fun MemberVisibility.toOpenApi(): Visibility =
    when (this) {
        MemberVisibility.PUBLIC -> Visibility.PUBLIC
        MemberVisibility.PROTECTED -> Visibility.PROTECTED
        MemberVisibility.PRIVATE -> Visibility.PRIVATE
        MemberVisibility.PACKAGE_PRIVATE -> Visibility.DEFAULT
    }

private fun AnnotationValue.notNullString(): String? =
    asString()?.takeIf { it != NULL_STRING }

private fun customAnnotationValue(value: Any?): Any? =
    when (value) {
        is String -> value.trimIndent()
        is RawType -> value.primitiveName ?: value.schemaName()
        is Map<*, *> -> {
            val fields =
                value
                    .entries
                    .mapNotNull { (key, nestedValue) ->
                        (key as? String)?.let { it to customAnnotationValue(nestedValue) }
                    }
                    .toMap()
            createObjectNode().addExtra(fields)
        }
        is List<*> -> createArrayNode().also { array ->
            value.forEach {
                when (val element = customAnnotationValue(it)) {
                    is Boolean -> array.add(element)
                    is Int -> array.add(element)
                    is Long -> array.add(element)
                    is Double -> array.add(element)
                    is Float -> array.add(element)
                    is Short -> array.add(element.toInt())
                    is Byte -> array.add(element.toInt())
                    is String -> array.add(element)
                    is JsonNode -> array.add(element)
                    else -> throw UnsupportedOperationException("[CustomAnnotation] Unsupported array value: $it")
                }
            }
        }
        else -> value
    }
