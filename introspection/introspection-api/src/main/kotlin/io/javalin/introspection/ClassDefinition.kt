package io.javalin.introspection

abstract class ClassDefinition(
    val simpleName: String,
    val fullName: String,
    val generics: List<ClassDefinition> = emptyList(),
    val structureType: StructureType = StructureType.DEFAULT,
    val primitiveName: String? = null,
) {

    open val nullable: Boolean? = null

    @InternalIntrospectionApi
    abstract val source: Any

    abstract fun isEnum(): Boolean

    abstract fun getEnumConstants(): List<EnumConstant>

    abstract fun getProperties(): List<PropertyProjection>

    abstract fun getAnnotations(): AnnotationSet

    val depth: Int
        get() = 1 + (generics.maxOfOrNull { it.depth } ?: 0)

    override fun toString(): String =
        when {
            generics.isEmpty() -> fullName
            else -> "$fullName<${generics.joinToString(", ")}>"
        }
}

class ArrayDefinition(
    item: ClassDefinition,
    override val nullable: Boolean? = null,
    @property:InternalIntrospectionApi
    override val source: Any,
    fullName: String = "${item.primitiveName ?: item.fullName}[]",
) : ClassDefinition(
    simpleName = fullName.substringAfterLast('.'),
    fullName = fullName,
    generics = listOf(item),
    structureType = StructureType.ARRAY,
) {
    override fun isEnum(): Boolean =
        false

    override fun getEnumConstants(): List<EnumConstant> =
        emptyList()

    override fun getProperties(): List<PropertyProjection> =
        emptyList()

    override fun getAnnotations(): AnnotationSet =
        EmptyAnnotationSet
}

enum class StructureType {
    DEFAULT,
    ARRAY,
    DICTIONARY,
}

data class EnumConstant(
    val name: String,
    val annotations: AnnotationSet,
)
