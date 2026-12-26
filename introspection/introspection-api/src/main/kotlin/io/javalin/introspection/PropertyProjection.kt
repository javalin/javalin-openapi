package io.javalin.introspection

class PropertyProjection(
    val name: String,
    val type: ClassDefinition,
    val accessor: Accessor,
    val nullable: Boolean? = when {
        type.primitiveName != null -> false
        else -> null
    },
    val visibility: MemberVisibility,
    val transient: Boolean,
    val annotations: AnnotationSet,
    @property:InternalIntrospectionApi
    val source: Any,
)

enum class Accessor { FIELD, GETTER, RECORD_COMPONENT }

enum class MemberVisibility { PUBLIC, PROTECTED, PACKAGE_PRIVATE, PRIVATE }

const val FLUENT_ACCESSOR_ANNOTATION = "io.javalin.openapi.OpenApiName"

fun isGetterName(name: String): Boolean {
    val prefixLength = when {
        name.startsWith("get") -> 3
        name.startsWith("is") -> 2
        else -> return false
    }
    val first = name.getOrNull(prefixLength) ?: return false
    return !first.isLowerCase() || name.getOrNull(prefixLength + 1)?.isUpperCase() == true
}

fun propertyName(getterName: String): String =
    when {
        getterName.startsWith("get") -> getterName.removePrefix("get")
        else -> getterName.removePrefix("is")
    }.replaceFirstChar { it.lowercase() }

fun propertyName(getterName: String, kotlinBoolean: Boolean): String =
    when {
        kotlinBoolean && getterName.startsWith("is") -> getterName
        else -> propertyName(getterName)
    }
