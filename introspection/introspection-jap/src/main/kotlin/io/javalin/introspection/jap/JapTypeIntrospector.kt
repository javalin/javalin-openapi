package io.javalin.introspection.jap

import io.javalin.introspection.Accessor
import io.javalin.introspection.AnnotationProjection
import io.javalin.introspection.AnnotationSet
import io.javalin.introspection.ArrayDefinition
import io.javalin.introspection.ClassDefinition
import io.javalin.introspection.CompileTimeIntrospector
import io.javalin.introspection.EnumConstant
import io.javalin.introspection.FLUENT_ACCESSOR_ANNOTATION
import io.javalin.introspection.InternalIntrospectionApi
import io.javalin.introspection.MemberVisibility
import io.javalin.introspection.PropertyProjection
import io.javalin.introspection.RepeatableAnnotationProjection
import io.javalin.introspection.StructureType
import io.javalin.introspection.StructureType.DEFAULT
import io.javalin.introspection.StructureType.DICTIONARY
import io.javalin.introspection.isGetterName
import io.javalin.introspection.propertyName
import java.lang.annotation.Inherited
import java.lang.annotation.Repeatable as JavaRepeatable
import javax.annotation.processing.RoundEnvironment
import javax.lang.model.element.AnnotationMirror
import javax.lang.model.element.AnnotationValue
import javax.lang.model.element.Element
import javax.lang.model.element.ElementKind
import javax.lang.model.element.ExecutableElement
import javax.lang.model.element.Modifier
import javax.lang.model.element.TypeElement
import javax.lang.model.element.VariableElement
import javax.lang.model.type.ArrayType
import javax.lang.model.type.DeclaredType
import javax.lang.model.type.ExecutableType
import javax.lang.model.type.PrimitiveType
import javax.lang.model.type.TypeKind
import javax.lang.model.type.TypeMirror
import javax.lang.model.type.TypeVariable
import javax.lang.model.type.WildcardType
import javax.lang.model.util.Elements
import javax.lang.model.util.SimpleAnnotationValueVisitor8
import javax.lang.model.util.Types

class JapTypeIntrospector(
    private val types: Types,
    private val elements: Elements,
    private val roundEnvProvider: () -> RoundEnvironment? = { null },
) : CompileTimeIntrospector {

    override fun introspect(source: Any): ClassDefinition {
        require(source is TypeMirror) { "JapTypeIntrospector expects a javax.lang.model.type.TypeMirror, got ${source::class.java.name}" }
        return resolve(source)
    }

    fun annotationsOf(element: Element): AnnotationSet =
        AnnotationsView(listOf(element), includeInherited = element is TypeElement)

    @OptIn(InternalIntrospectionApi::class)
    override fun typesAnnotatedWith(annotationType: Class<out Annotation>, assignableTo: ClassDefinition?): List<ClassDefinition> {
        val roundEnv = roundEnvProvider() ?: return emptyList()
        val target = assignableTo?.source as? TypeMirror
        return roundEnv.getElementsAnnotatedWith(annotationType)
            .filterIsInstance<TypeElement>()
            .filter { target == null || types.isAssignable(it.asType(), target) }
            .map { resolve(it.asType()) }
    }

    private fun resolve(mirror: TypeMirror, visiting: Set<Element> = emptySet()): ClassDefinition =
        when (mirror) {
            is TypeVariable -> when {
                mirror.asElement() in visiting -> resolve(objectMirror())
                else -> resolve(mirror.upperBound, visiting = visiting + mirror.asElement())
            }
            is WildcardType -> resolve(mirror.extendsBound ?: objectMirror(), visiting = visiting)
            is ArrayType -> ArrayDefinition(
                item = resolve(mirror.componentType, visiting = visiting),
                source = mirror,
            )
            is PrimitiveType -> Definition(
                mirror = types.boxedClass(mirror).asType() as DeclaredType,
                primitiveName = mirror.kind.name.lowercase(),
            )
            is DeclaredType -> {
                val erasure = types.erasure(mirror)

                fun argument(index: Int, container: String): ClassDefinition {
                    val target = erasureOf(container)
                    var current = mirror
                    while (!types.isSameType(types.erasure(current), target)) {
                        current = types.directSupertypes(current).filterIsInstance<DeclaredType>()
                            .firstOrNull { types.isAssignable(types.erasure(it), target) } ?: break
                    }
                    val arguments = (current as DeclaredType).typeArguments
                    return resolve(arguments.getOrElse(index) { objectMirror() }, visiting = visiting)
                }

                when {
                    types.isAssignable(erasure, erasureOf("java.util.Map")) -> Definition(
                        mirror = mirror,
                        generics = listOf(argument(0, "java.util.Map"), argument(1, "java.util.Map")),
                        structureType = DICTIONARY,
                    )
                    types.isAssignable(erasure, erasureOf("java.util.Collection")) -> ArrayDefinition(
                        item = argument(0, "java.util.Collection"),
                        source = mirror,
                        fullName = erasure.toString(),
                    )
                    else -> Definition(
                        mirror = mirror,
                        generics = mirror.typeArguments.map { resolve(it, visiting = visiting) },
                    )
                }
            }
            else -> resolve(objectMirror())
        }

    private fun objectMirror(): TypeMirror =
        elements.getTypeElement(Any::class.java.name).asType()

    private fun erasureOf(name: String): TypeMirror =
        types.erasure(elements.getTypeElement(name).asType())

    private val annotationMirrorValueVisitor = object : SimpleAnnotationValueVisitor8<Any?, Nothing?>() {
        override fun defaultAction(value: Any?, p: Nothing?): Any? =
            value

        override fun visitType(type: TypeMirror, p: Nothing?): Any =
            resolve(type)

        override fun visitEnumConstant(constant: VariableElement, p: Nothing?): Any =
            constant.simpleName.toString()

        override fun visitArray(values: MutableList<out AnnotationValue>, p: Nothing?): Any =
            values.map { it.accept(this, null) }

        override fun visitAnnotation(annotation: AnnotationMirror, p: Nothing?): Any =
            mirrorValues(annotation)
    }

    private fun mirrorValues(mirror: AnnotationMirror): Map<String, Any?> =
        elements
            .getElementValuesWithDefaults(mirror)
            .entries
            .associate { (member, value) -> member.simpleName.toString() to value.accept(annotationMirrorValueVisitor, null) }

    private inner class Definition(
        private val mirror: DeclaredType,
        generics: List<ClassDefinition> = emptyList(),
        structureType: StructureType = DEFAULT,
        primitiveName: String? = null,
        private val element: TypeElement = mirror.asElement() as TypeElement,
    ) : ClassDefinition(
        simpleName = element.simpleName.toString(),
        fullName = element.qualifiedName.toString(),
        generics = generics,
        structureType = structureType,
        primitiveName = primitiveName,
    ) {

        @InternalIntrospectionApi
        override val source: Any
            get() = mirror

        override fun isEnum(): Boolean =
            element.kind == ElementKind.ENUM

        override fun getEnumConstants(): List<EnumConstant> =
            element
                .takeIf { it.kind == ElementKind.ENUM }
                ?.enclosedElements
                ?.filter { it.kind == ElementKind.ENUM_CONSTANT }
                ?.map {
                    EnumConstant(
                        name = it.simpleName.toString(),
                        annotations = AnnotationsView(sources = listOf(it)),
                    )
                }
                .orEmpty()

        override fun getAnnotations(): AnnotationSet =
            AnnotationsView(
                sources = listOf(element),
                includeInherited = true,
            )

        override fun getProperties(): List<PropertyProjection> {
            val recordProperties = element.recordComponents.map { component ->
                val backingField = element.enclosedElements.firstOrNull {
                    it.kind == ElementKind.FIELD && it.simpleName == component.simpleName
                }
                PropertyProjection(
                    name = component.simpleName.toString(),
                    type = resolve(returnTypeOf(component.accessor)),
                    accessor = Accessor.RECORD_COMPONENT,
                    visibility = MemberVisibility.PUBLIC,
                    transient = false,
                    source = component.accessor,
                    annotations = AnnotationsView(listOfNotNull(component.accessor, backingField, component)),
                )
            }
            val recordPropertyNames = recordProperties.map { it.name }
            val accessors = element.recordComponents.map { it.accessor }

            val otherProperties = elements.getAllMembers(element).mapNotNull { member ->
                when {
                    member in accessors -> null
                    member is ExecutableElement && member.isGetter() -> {
                        val name = member.propertyName()
                        if (name in recordPropertyNames) {
                            return@mapNotNull null
                        }
                        PropertyProjection(
                            name = name,
                            type = resolve(returnTypeOf(member)),
                            accessor = Accessor.GETTER,
                            visibility = member.visibility(),
                            transient = false,
                            source = member,
                            annotations = AnnotationsView(listOf(member)),
                        )
                    }
                    element.kind != ElementKind.RECORD && member is VariableElement && member.isInstanceField() -> {
                        PropertyProjection(
                            name = member.simpleName.toString(),
                            type = resolve(types.asMemberOf(receiver, member)),
                            accessor = Accessor.FIELD,
                            visibility = member.visibility(),
                            transient = Modifier.TRANSIENT in member.modifiers,
                            source = member,
                            annotations = AnnotationsView(listOf(member)),
                        )
                    }
                    else -> null
                }
            }
            return recordProperties + otherProperties
        }

        private val receiver: DeclaredType
            get() = when {
                mirror.typeArguments.isEmpty() && element.typeParameters.isNotEmpty() -> element.asType() as DeclaredType
                else -> mirror
            }

        private fun returnTypeOf(getter: ExecutableElement): TypeMirror =
            (types.asMemberOf(receiver, getter) as ExecutableType).returnType

        private fun ExecutableElement.propertyName(): String {
            val name = simpleName.toString()
            val owner = enclosingElement
            return when {
                name.startsWith("is") && owner.getAnnotation(Metadata::class.java) != null &&
                    returnType.kind == TypeKind.BOOLEAN -> name
                else -> propertyName(name)
            }
        }

        private fun ExecutableElement.isGetter(): Boolean =
            when {
                kind != ElementKind.METHOD -> false
                Modifier.STATIC in modifiers -> false
                parameters.isNotEmpty() || enclosingElement.toString() == Any::class.java.name -> false
                returnType.kind == TypeKind.VOID -> false
                else ->
                    isGetterName(simpleName.toString()) ||
                        annotationMirrors.any { it.annotationType.toString() == FLUENT_ACCESSOR_ANNOTATION }
            }

        private fun VariableElement.isInstanceField(): Boolean =
            kind == ElementKind.FIELD && Modifier.STATIC !in modifiers

        private fun Element.visibility(): MemberVisibility =
            when {
                Modifier.PUBLIC in modifiers -> MemberVisibility.PUBLIC
                Modifier.PROTECTED in modifiers -> MemberVisibility.PROTECTED
                Modifier.PRIVATE in modifiers -> MemberVisibility.PRIVATE
                else -> MemberVisibility.PACKAGE_PRIVATE
            }
    }

    private inner class AnnotationsView(
        private val sources: List<Element>,
        private val includeInherited: Boolean = false,
    ) : AnnotationSet {

        private fun mirrors(source: Element): List<AnnotationMirror> {
            if (!includeInherited) {
                return source.annotationMirrors
            }

            val superclass = (source as? TypeElement)?.superclass
            val inherited =
                generateSequence(superclass) { mirror -> (types.asElement(mirror) as? TypeElement)?.superclass }
                    .mapNotNull { types.asElement(it) as? TypeElement }
                    .takeWhile { it.qualifiedName.toString() != Any::class.java.name }
                    .flatMap { supertype ->
                        supertype
                            .annotationMirrors
                            .filter { it.annotationType.asElement().hasAnnotation(Inherited::class.java) }
                    }
                    .toList()

            return source.annotationMirrors + inherited
        }

        override fun contains(simpleName: String): Boolean =
            sources.any { source ->
                mirrors(source).any {
                    it.annotationType.asElement().simpleName.contentEquals(simpleName)
                }
            }

        override fun find(type: Class<out Annotation>): AnnotationProjection? =
            sources
                .firstNotNullOfOrNull { source -> mirrors(source).firstOrNull { it.named(type) } }
                ?.let { JapAnnotationProjection(it) }

        override fun findAll(type: Class<out Annotation>): List<AnnotationProjection> {
            val annotationMirrors = sources.flatMap { mirrors(it) }
            val direct = annotationMirrors.filter { it.named(type) }.map { JapAnnotationProjection(it) }
            // javac wraps repeated annotations in their @Repeatable container; unwrap its `value` array
            val containerName = type.getAnnotation(JavaRepeatable::class.java)?.value?.java?.canonicalName
            val container = containerName?.let { name -> annotationMirrors.firstOrNull { it.named(name) } }
            val repeated = (container?.let { mirrorValues(it)["value"] } as? List<*>)
                ?.filterIsInstance<Map<String, Any?>>()
                ?.map { RepeatableAnnotationProjection(type.simpleName, it) }
                .orEmpty()
            return direct + repeated
        }

        override fun all(): List<AnnotationProjection> =
            sources
                .flatMap { mirrors(it) }
                .distinctBy { it.annotationType.asElement() }
                .map { JapAnnotationProjection(it) }

        private fun AnnotationMirror.named(qualifiedName: String): Boolean =
            (annotationType.asElement() as? TypeElement)
                ?.qualifiedName
                ?.contentEquals(qualifiedName) == true

        private fun AnnotationMirror.named(type: Class<out Annotation>): Boolean =
            named(type.name) || type.canonicalName?.let { named(it) } == true

        private fun Element.hasAnnotation(type: Class<out Annotation>): Boolean =
            annotationMirrors.any { it.named(type) }

    }

    private inner class JapAnnotationProjection(private val mirror: AnnotationMirror) : AnnotationProjection {

        override val simpleName: String
            get() = mirror.annotationType.asElement().simpleName.toString()

        override val metadata: AnnotationSet
            get() = AnnotationsView(listOf(mirror.annotationType.asElement()))

        override val values: Map<String, Any?>
            get() = mirrorValues(mirror)

    }
}
