package io.javalin.openapi.experimental

import io.javalin.introspection.ClassDefinition
import io.javalin.openapi.experimental.StructureType.DEFAULT
import java.util.Objects

class OpenApiType(
    val simpleName: String,
    val fullName: String,
    val generics: List<OpenApiType> = emptyList(),
    val structureType: StructureType = DEFAULT,
    val extra: MutableList<Extra> = mutableListOf(),
    val definition: ClassDefinition? = null,
) {
    private val declaration: String
        get() = definition?.fullName ?: fullName

    internal val identity: String
        get() = when {
            generics.isEmpty() -> declaration
            else -> declaration + generics.joinToString(prefix = "<", postfix = ">") { it.identity }
        }

    internal val componentName: String
        get() = when {
            generics.isEmpty() -> simpleName
            simpleName.endsWith("[]") -> "Array_${generics.single().componentName}"
            else -> simpleName + generics.joinToString(separator = "_", prefix = "_") { it.componentName }
        }

    internal fun expands(parent: OpenApiType): Boolean {
        if (declaration != parent.declaration || generics.isEmpty() || this == parent) return false
        val current = definition ?: return false
        if (current.depth <= (parent.definition?.depth ?: 0)) return false
        return current.getProperties().any { property ->
            property.type.fullName == declaration && property.type.depth > current.depth
        }
    }

    override fun equals(other: Any?): Boolean =
        other is OpenApiType
            && declaration == other.declaration
            && generics == other.generics
            && structureType == other.structureType

    override fun hashCode(): Int =
        Objects.hash(declaration, generics, structureType)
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

internal fun OpenApiType.mergeExtraFrom(other: OpenApiType): Boolean {
    val missingExtra = other.extra.filterNot(extra::contains)
    if (missingExtra.isEmpty()) return false
    extra.addAll(missingExtra)
    return true
}
