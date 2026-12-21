package io.javalin.introspection.runtime

import io.javalin.introspection.Accessor
import io.javalin.introspection.AnnotationProjection
import io.javalin.introspection.AnnotationSet
import io.javalin.introspection.ArrayDefinition
import io.javalin.introspection.ClassDefinition
import io.javalin.introspection.EnumConstant
import io.javalin.introspection.FLUENT_ACCESSOR_ANNOTATION
import io.javalin.introspection.InternalIntrospectionApi
import io.javalin.introspection.PropertyProjection
import io.javalin.introspection.StructureType
import io.javalin.introspection.StructureType.DEFAULT
import io.javalin.introspection.StructureType.DICTIONARY
import io.javalin.introspection.TypeIntrospector
import io.javalin.introspection.MemberVisibility
import io.javalin.introspection.isGetterName
import io.javalin.introspection.propertyName
import java.lang.reflect.AnnotatedElement
import java.lang.reflect.Array as JavaArray
import java.lang.reflect.Field
import java.lang.reflect.GenericArrayType
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.TypeVariable
import java.lang.reflect.WildcardType

class ReflectionTypeIntrospector : TypeIntrospector {

    override fun introspect(source: Any): ClassDefinition {
        require(source is Type) { "ReflectionTypeIntrospector expects a java.lang.reflect.Type, got ${source::class.java.name}" }
        return reflect(source)
    }
}

private typealias Bindings = Map<TypeVariable<*>, ClassDefinition>

private fun reflect(
    type: Type,
    bindings: Bindings = emptyMap(),
    visiting: Set<TypeVariable<*>> = emptySet(),
): ClassDefinition {
    fun resolve(argument: Type): ClassDefinition =
        reflect(type = argument, bindings = bindings, visiting = visiting)

    return when (type) {
        is GenericArrayType -> ArrayDefinition(item = resolve(type.genericComponentType), source = type)
        is WildcardType -> resolve(type.upperBounds.firstOrNull() ?: Any::class.java)
        is TypeVariable<*> -> bindings[type] ?: when {
            type in visiting -> resolve(Any::class.java)
            else -> reflect(
                type = type.bounds.firstOrNull() ?: Any::class.java,
                bindings = bindings,
                visiting = visiting + type,
            )
        }
        is ParameterizedType -> declared(
            erasure = type.rawType as Class<*>,
            arguments = type.actualTypeArguments.map(::resolve),
        )
        is Class<*> -> when {
            type.isArray -> ArrayDefinition(item = resolve(type.componentType), source = type)
            type.isPrimitive -> ReflectionClassDefinition(erasure = type.kotlin.javaObjectType, sourceType = type)
            else -> declared(type)
        }
        else -> resolve(Any::class.java)
    }
}

private fun declared(erasure: Class<*>, arguments: List<ClassDefinition> = emptyList()): ClassDefinition {
    fun containerArguments(target: Class<*>): List<ClassDefinition> {
        var current = erasure
        var resolved = arguments
        while (current != target) {
            val parents = listOfNotNull(current.genericSuperclass) + current.genericInterfaces
            val parent = parents.firstOrNull {
                val raw = (it as? ParameterizedType)?.rawType ?: it
                raw is Class<*> && target.isAssignableFrom(raw)
            } ?: break
            val bindings: Bindings = current.typeParameters.zip(resolved).toMap()
            resolved = (parent as? ParameterizedType)?.actualTypeArguments.orEmpty().map { reflect(it, bindings) }
            current = ((parent as? ParameterizedType)?.rawType ?: parent) as Class<*>
        }
        return target.typeParameters.indices.map { index ->
            resolved.getOrElse(index) { ReflectionClassDefinition(Any::class.java) }
        }
    }

    return when {
        Map::class.java.isAssignableFrom(erasure) -> ReflectionClassDefinition(
            erasure = erasure,
            generics = containerArguments(Map::class.java),
            structureType = DICTIONARY,
        )
        Collection::class.java.isAssignableFrom(erasure) -> ArrayDefinition(
            item = containerArguments(Collection::class.java).single(),
            source = erasure,
            fullName = erasure.canonicalName ?: erasure.name,
        )
        else -> ReflectionClassDefinition(erasure = erasure, generics = arguments)
    }
}

private class ReflectionClassDefinition(
    private val erasure: Class<*>,
    generics: List<ClassDefinition> = emptyList(),
    structureType: StructureType = DEFAULT,
    sourceType: Class<*> = erasure,
) : ClassDefinition(
    simpleName = erasure.simpleName.ifEmpty { erasure.name.substringAfterLast('.') },
    fullName = erasure.canonicalName ?: erasure.name,
    generics = generics,
    structureType = structureType,
    primitiveName = sourceType.name.takeIf { sourceType.isPrimitive },
) {

    @InternalIntrospectionApi
    override val source: Any = sourceType

    override fun isEnum(): Boolean =
        erasure.isEnum

    override fun getEnumConstants(): List<EnumConstant> {
        if (!erasure.isEnum) {
            return emptyList()
        }

        return erasure.enumConstants.map { constant ->
            val name = (constant as Enum<*>).name
            val field = runCatching { erasure.getDeclaredField(name) }.getOrNull()
            EnumConstant(
                name = name,
                annotations = ReflectionAnnotations(listOfNotNull(field)),
            )
        }
    }

    override fun getProperties(): List<PropertyProjection> {
        val bindings = mutableMapOf<TypeVariable<*>, ClassDefinition>()

        fun bind(type: Class<*>, arguments: List<ClassDefinition>) {
            bindings.putAll(type.typeParameters.zip(arguments))
            val parents = listOfNotNull(type.genericSuperclass) + type.genericInterfaces
            for (parent in parents) {
                when (parent) {
                    is Class<*> -> bind(type = parent, arguments = emptyList())
                    is ParameterizedType -> {
                        val resolved = parent.actualTypeArguments.map { reflect(it, bindings = bindings) }
                        bind(type = parent.rawType as Class<*>, arguments = resolved)
                    }
                }
            }
        }

        bind(type = erasure, arguments = generics)
        return collectProperties(clazz = erasure, bindings = bindings)
    }

    override fun getAnnotations(): AnnotationSet =
        ReflectionAnnotations(listOf(erasure))
}

private fun collectProperties(clazz: Class<*>, bindings: Bindings): List<PropertyProjection> {
    val properties = mutableListOf<PropertyProjection>()
    val getterNames = mutableSetOf<String>()
    val components = clazz.recordComponents.orEmpty()
    val componentNames = components.map { it.name }

    components.mapTo(properties) { component ->
        getterNames.add(component.accessor.name)
        val backingField = runCatching { clazz.getDeclaredField(component.name) }.getOrNull()
        PropertyProjection(
            name = component.name,
            type = reflect(component.genericType, bindings = bindings),
            accessor = Accessor.RECORD_COMPONENT,
            visibility = MemberVisibility.PUBLIC,
            transient = false,
            source = component.accessor,
            annotations = ReflectionAnnotations(listOfNotNull(component.accessor, backingField, component)),
        )
    }

    for (method in clazz.methods) {
        if (Modifier.isStatic(method.modifiers) || method.isBridge || method.isSynthetic) continue
        if (method.parameterCount != 0 || method.declaringClass == Any::class.java) continue
        if (method.returnType == Void.TYPE || !method.isPropertyGetter()) continue
        if (propertyName(method.name) in componentNames) continue
        if (getterNames.add(method.name)) {
            properties += method.toProperty(bindings)
        }
    }

    for (method in nonPublicGettersHierarchy(clazz)) {
        if (propertyName(method.name) in componentNames) continue
        if (getterNames.add(method.name)) {
            properties += method.toProperty(bindings)
        }
    }

    if (clazz.isRecord) {
        return properties
    }

    for (field in declaredFieldsHierarchy(clazz)) {
        if (Modifier.isStatic(field.modifiers) || field.isSynthetic) continue
        properties += PropertyProjection(
            name = field.name,
            type = reflect(field.genericType, bindings = bindings),
            accessor = Accessor.FIELD,
            visibility = visibilityOf(field.modifiers),
            transient = Modifier.isTransient(field.modifiers),
            source = field,
            annotations = ReflectionAnnotations(listOf(field)),
        )
    }

    return properties
}

private fun Method.toProperty(bindings: Bindings): PropertyProjection =
    PropertyProjection(
        name = when {
            name.startsWith("is") && declaringClass.isAnnotationPresent(Metadata::class.java) &&
                returnType == Boolean::class.javaPrimitiveType -> name
            else -> propertyName(name)
        },
        type = reflect(genericReturnType, bindings = bindings),
        accessor = Accessor.GETTER,
        visibility = visibilityOf(modifiers),
        transient = false,
        source = this,
        annotations = ReflectionAnnotations(listOf(this)),
    )

private fun Method.isPropertyGetter(): Boolean =
    isGetterName(name) || annotations.any { it.annotationClass.java.name == FLUENT_ACCESSOR_ANNOTATION }

private fun visibilityOf(modifiers: Int): MemberVisibility =
    when {
        Modifier.isPublic(modifiers) -> MemberVisibility.PUBLIC
        Modifier.isProtected(modifiers) -> MemberVisibility.PROTECTED
        Modifier.isPrivate(modifiers) -> MemberVisibility.PRIVATE
        else -> MemberVisibility.PACKAGE_PRIVATE
    }

private fun declaredFieldsHierarchy(clazz: Class<*>): List<Field> {
    val fields = mutableListOf<Field>()
    var current: Class<*>? = clazz
    while (current != null && current != Any::class.java) {
        current.declaredFields.filterTo(fields) { field ->
            memberIsInheritedBy(
                type = clazz,
                declaringClass = field.declaringClass,
                modifiers = field.modifiers,
            )
        }
        current = current.superclass
    }
    return fields
}

private fun nonPublicGettersHierarchy(clazz: Class<*>): List<Method> {
    val getters = mutableListOf<Method>()
    var current: Class<*>? = clazz
    while (current != null && current != Any::class.java) {
        for (method in current.declaredMethods) {
            val modifiers = method.modifiers
            if (Modifier.isStatic(modifiers) || Modifier.isPublic(modifiers) || method.isBridge || method.isSynthetic) continue
            if (method.parameterCount != 0 || method.returnType == Void.TYPE || !method.isPropertyGetter()) continue
            if (memberIsInheritedBy(clazz, method.declaringClass, modifiers)) {
                getters += method
            }
        }
        current = current.superclass
    }
    return getters
}

private fun memberIsInheritedBy(
    type: Class<*>,
    declaringClass: Class<*>,
    modifiers: Int,
): Boolean =
    when {
        declaringClass == type -> true
        Modifier.isPrivate(modifiers) -> false
        Modifier.isPublic(modifiers) || Modifier.isProtected(modifiers) -> true
        else -> declaringClass.packageName == type.packageName
    }

private class ReflectionAnnotations(private val sources: List<AnnotatedElement>) : AnnotationSet {

    override fun contains(simpleName: String): Boolean =
        sources.any { source -> source.annotations.any { it.annotationClass.simpleName == simpleName } }

    override fun find(type: Class<out Annotation>): AnnotationProjection? =
        sources.firstNotNullOfOrNull { it.getAnnotation(type) }?.let { ReflectionAnnotationProjection(it) }

    override fun findAll(type: Class<out Annotation>): List<AnnotationProjection> =
        sources.flatMap { it.getAnnotationsByType(type).toList() }.map { ReflectionAnnotationProjection(it) }

    override fun all(): List<AnnotationProjection> =
        sources.flatMap { it.annotations.toList() }.distinctBy { it.annotationClass }.map { ReflectionAnnotationProjection(it) }
}

private class ReflectionAnnotationProjection(private val annotation: Annotation) : AnnotationProjection {

    override val simpleName: String
        get() = annotation.annotationClass.java.simpleName

    override val metadata: AnnotationSet
        get() = ReflectionAnnotations(listOf(annotation.annotationClass.java))

    override val values: Map<String, Any?>
        get() = annotationToMap(annotation)
}

private fun annotationToMap(annotation: Annotation): Map<String, Any?> =
    annotation.annotationClass.java.declaredMethods.associate {
        it.trySetAccessible()
        it.name to normalize(it.invoke(annotation))
    }

private fun normalize(value: Any?): Any? =
    when {
        value is Class<*> -> reflect(value)
        value is Enum<*> -> value.name
        value is Annotation -> annotationToMap(value)
        value is Array<*> -> value.map { normalize(it) }
        value != null && value::class.java.isArray ->
            (0 until JavaArray.getLength(value)).map { normalize(JavaArray.get(value, it)) }
        else -> value
    }
