package io.javalin.introspection

import java.lang.annotation.Repeatable as JavaRepeatable

interface AnnotationSet {

    fun all(): List<AnnotationProjection>

    fun find(type: Class<out Annotation>): AnnotationProjection?

    fun findAll(type: Class<out Annotation>): List<AnnotationProjection>

    fun contains(simpleName: String): Boolean

    fun contains(type: Class<out Annotation>): Boolean =
        find(type) != null

}

fun AnnotationSet.repeatedAnnotations(type: Class<out Annotation>): List<AnnotationProjection> {
    val container = type.getAnnotation(JavaRepeatable::class.java)?.value?.java ?: return emptyList()
    val values = find(container)?.get("value")?.asList() ?: return emptyList()
    return values
        .filterIsInstance<Map<String, Any?>>()
        .map { RepeatableAnnotationProjection(type.simpleName, it) }
}

interface AnnotationProjection {

    val simpleName: String

    val metadata: AnnotationSet

    val values: Map<String, Any?>

    operator fun get(member: String): AnnotationValue =
        AnnotationValue(values[member])

}

data class AnnotationValue(private val value: Any?) {

    fun raw(): Any? =
        value

    fun asString(): String? =
        value as? String

    fun asBoolean(): Boolean? =
        value as? Boolean

    fun asClassDefinition(): ClassDefinition? =
        value as? ClassDefinition

    fun asClassDefinitions(): List<ClassDefinition> =
        asList().filterIsInstance<ClassDefinition>()

    fun asList(): List<*> =
        value as? List<*> ?: emptyList<Any?>()

    fun asMap(): Map<*, *>? =
        value as? Map<*, *>

}

class RepeatableAnnotationProjection(
    override val simpleName: String,
    override val values: Map<String, Any?>,
) : AnnotationProjection {
    override val metadata: AnnotationSet = EmptyAnnotationSet
}

internal object EmptyAnnotationSet : AnnotationSet {
    override fun all(): List<AnnotationProjection> =
        emptyList()
    override fun find(type: Class<out Annotation>): AnnotationProjection? =
        null
    override fun findAll(type: Class<out Annotation>): List<AnnotationProjection> =
        emptyList()
    override fun contains(simpleName: String): Boolean =
        false
}
