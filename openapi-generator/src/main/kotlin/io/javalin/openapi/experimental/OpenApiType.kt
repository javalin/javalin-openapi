package io.javalin.openapi.experimental

import io.javalin.introspection.ClassDefinition
import io.javalin.introspection.StructureType as RawStructure
import io.javalin.openapi.experimental.StructureType.DEFAULT
import java.util.Objects

class OpenApiType(
    val simpleName: String,
    val fullName: String,
    val generics: List<OpenApiType> = emptyList(),
    val structureType: StructureType = DEFAULT,
    val extra: MutableList<CustomProperty> = mutableListOf(),
    val definition: ClassDefinition? = null,
) {
    private val declaration: String
        get() = definition?.fullName ?: fullName

    internal val nullable: Boolean
        get() = definition?.nullable == true

    private val argumentIdentity: String
        get() = if (nullable) "$identity?" else identity

    private val argumentName: String
        get() = if (nullable) "Nullable_$componentName" else componentName

    internal val identity: String
        get() = when {
            generics.isEmpty() -> declaration
            else -> declaration + generics.joinToString(prefix = "<", postfix = ">") { it.argumentIdentity }
        }

    internal val componentName: String
        get() = when {
            generics.isEmpty() -> simpleName
            simpleName.endsWith("[]") -> "Array_${generics.single().argumentName}"
            else -> simpleName + generics.joinToString(separator = "_", prefix = "_") { it.argumentName }
        }

    internal fun detached(): OpenApiType =
        OpenApiType(
            simpleName = simpleName,
            fullName = fullName,
            generics = generics,
            structureType = structureType,
            extra = extra.toMutableList(),
            definition = definition,
        )

    internal fun expands(parent: OpenApiType): Boolean {
        if (declaration != parent.declaration || generics.isEmpty() || this == parent) return false
        val current = definition ?: return false
        if (current.depth <= (parent.definition?.depth ?: 0)) return false
        return current.getProperties().any { property ->
            var nested = property.type
            while (nested.structureType != RawStructure.DEFAULT) {
                nested = nested.generics.last()
            }
            nested.fullName == declaration && nested.depth > current.depth
        }
    }

    override fun equals(other: Any?): Boolean =
        other is OpenApiType
            && identity == other.identity
            && structureType == other.structureType

    override fun hashCode(): Int =
        Objects.hash(identity, structureType)
}

enum class StructureType {
    DEFAULT,
    ARRAY,
    DICTIONARY,
}

interface Extra

data class CustomProperty(
    val name: String,
    val type: OpenApiType,
) : Extra

internal fun OpenApiType.mergeExtraFrom(other: OpenApiType): Boolean =
    extra.addAll(other.extra.filterNot(extra::contains))
