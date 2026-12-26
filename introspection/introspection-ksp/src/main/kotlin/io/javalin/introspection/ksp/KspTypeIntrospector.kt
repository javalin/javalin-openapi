package io.javalin.introspection.ksp

import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.getDeclaredFunctions
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSDeclarationContainer
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.KSTypeArgument
import com.google.devtools.ksp.symbol.KSTypeParameter
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Nullability
import com.google.devtools.ksp.symbol.Origin
import com.google.devtools.ksp.symbol.Visibility as KspVisibility
import io.javalin.introspection.Accessor
import io.javalin.introspection.AnnotationProjection
import io.javalin.introspection.AnnotationSet
import io.javalin.introspection.ArrayDefinition
import io.javalin.introspection.ClassDefinition
import io.javalin.introspection.CompileTimeIntrospector
import io.javalin.introspection.EnumConstant
import io.javalin.introspection.FLUENT_ACCESSOR_ANNOTATION
import io.javalin.introspection.InternalIntrospectionApi
import io.javalin.introspection.PropertyProjection
import io.javalin.introspection.StructureType
import io.javalin.introspection.StructureType.ARRAY
import io.javalin.introspection.StructureType.DEFAULT
import io.javalin.introspection.StructureType.DICTIONARY
import io.javalin.introspection.MemberVisibility
import io.javalin.introspection.isGetterName
import io.javalin.introspection.propertyName
import io.javalin.introspection.repeatedAnnotations
import java.lang.annotation.Inherited

class UnresolvedTypeException(val type: String) : RuntimeException(type)

class UnsupportedRecordException(val type: String) : RuntimeException(type)

class KspTypeIntrospector(private val resolver: Resolver) : CompileTimeIntrospector {

    private val mapType = builtin("kotlin.collections.Map")
    private val collectionType = builtin("kotlin.collections.Collection")
    private val primitives =
        listOf(Boolean::class, Byte::class, Short::class, Int::class, Long::class, Float::class, Double::class, Char::class)
            .associate { it.qualifiedName to it.javaPrimitiveType!!.name }

    override fun introspect(source: Any): ClassDefinition {
        require(source is KSType) { "KspTypeIntrospector expects a com.google.devtools.ksp.symbol.KSType, got ${source::class.java.name}" }
        return resolve(source)
    }

    fun introspect(qualifiedName: String): ClassDefinition {
        val declaration = resolver.getClassDeclarationByName(resolver.getKSNameFromString(qualifiedName))
            ?: error("KSP cannot resolve $qualifiedName")
        return resolve(declaration.asStarProjectedType())
    }

    fun annotationsOf(annotated: KSAnnotated): AnnotationSet =
        KspAnnotations(annotated)

    // getSymbolsWithAnnotation only sees new and deferred symbols. A generated subtype can also change earlier schemas.
    fun symbolsAnnotatedWith(vararg types: Class<out Annotation>): Sequence<KSDeclaration> =
        resolver
            .getAllFiles()
            .flatMap(::declarations)
            .filter { symbol -> symbol.annotations.any { annotation -> types.any { annotation.named(it) } } }

    private fun declarations(container: KSDeclarationContainer): Sequence<KSDeclaration> =
        sequence {
            for (declaration in container.declarations) {
                yield(declaration)
                if (declaration is KSClassDeclaration) yieldAll(declarations(declaration))
            }
        }

    private fun KSAnnotation.named(type: Class<out Annotation>): Boolean {
        val qualifiedName = qualifiedName()
        return qualifiedName == type.name || qualifiedName == type.canonicalName
    }

    private fun KSAnnotation.qualifiedName(): String? =
        annotationType.resolve().declaration.qualifiedName?.asString()

    @OptIn(InternalIntrospectionApi::class)
    override fun typesAnnotatedWith(annotationType: Class<out Annotation>, assignableTo: ClassDefinition?): List<ClassDefinition> {
        val target = assignableTo?.source as? KSType
        return symbolsAnnotatedWith(annotationType)
            .filterIsInstance<KSClassDeclaration>()
            .map { it.asStarProjectedType() }
            .filter { target == null || target.isAssignableFrom(it) }
            .map { resolve(it, classLiteral = true) }
            .toList()
    }

    private fun resolve(
        type: KSType,
        visiting: Set<KSType> = emptySet(),
        classLiteral: Boolean = false,
    ): ClassDefinition {
        if (type.isError) throw UnresolvedTypeException(type.toString())
        val declaration = type.declaration
        if (declaration is KSTypeAlias) {
            val expanded = substitute(declaration.type.resolve(), declaration.typeParameters, type.arguments)
            val target = when {
                type.isMarkedNullable -> expanded.makeNullable()
                else -> expanded
            }
            return resolve(type = target, visiting = visiting, classLiteral = classLiteral)
        }
        if (declaration is KSTypeParameter) {
            val bound = declaration.bounds.firstOrNull()?.resolve()
            return when {
                bound == null || visiting.any { it.declaration == declaration } -> resolve(resolver.builtIns.anyType)
                else -> resolve(bound.makeNotNullable(), visiting = visiting + type)
            }
        }

        fun argument(index: Int, container: KSType? = null): ClassDefinition {
            var current = type
            while (container != null && current.declaration != container.declaration) {
                val owner = current.declaration as? KSClassDeclaration ?: break
                val parent = owner.superTypes.map { it.resolve() }
                    .firstOrNull { container.isAssignableFrom(it.starProjection()) } ?: break
                current = substitute(parent, owner.typeParameters, current.arguments)
            }
            val argument = current.arguments.getOrNull(index)?.type?.resolve() ?: resolver.builtIns.anyType
            return resolve(argument, visiting = visiting + type)
        }

        fun KSType.depth(): Int =
            1 + (arguments.maxOfOrNull { it.type?.resolve()?.depth() ?: 0 } ?: 0)

        val parent = visiting.lastOrNull { it.declaration == declaration }
        val name = declaration.qualifiedName?.asString()
        val projected = type.makeNotNullable().starProjection()
        val primitiveItem = name?.takeIf { it.endsWith("Array") }?.removeSuffix("Array")
        return when {
            parent != null && type.depth() >= parent.depth() -> Definition(type = type, generics = emptyList())
            mapType?.isAssignableFrom(projected) == true -> Definition(
                type = type,
                structureType = DICTIONARY,
                generics = listOf(argument(0, mapType), argument(1, mapType)),
            )
            collectionType?.isAssignableFrom(projected) == true -> Definition(
                type = type,
                structureType = ARRAY,
                generics = listOf(argument(0, collectionType)),
            )
            name == "kotlin.Array" -> {
                val item = argument(0)
                ArrayDefinition(item = item, nullable = type.nullable(), source = type, fullName = "${item.fullName}[]")
            }
            primitiveItem != null && primitiveItem in primitives -> {
                val item = requireNotNull(builtin(primitiveItem))
                ArrayDefinition(item = resolve(item), nullable = type.nullable(), source = type)
            }
            else -> Definition(
                type = type,
                generics = when {
                    classLiteral -> emptyList()
                    else -> type.arguments.indices.map { argument(it) }
                },
                primitiveName = primitives[name],
            )
        }
    }

    private fun substitute(type: KSType, parameters: List<KSTypeParameter>, arguments: List<KSTypeArgument>): KSType {
        if (parameters.isEmpty() || type.arguments.isEmpty()) return type
        return type.replace(type.arguments.map { argument ->
            val nested = argument.type?.resolve() ?: return@map argument
            val replacement = arguments.getOrNull(parameters.indexOf(nested.declaration))
            when {
                replacement != null && !nested.isMarkedNullable -> replacement
                else -> {
                    val resolved = replacement?.type?.resolve()?.makeNullable() ?: substitute(nested, parameters, arguments)
                    resolver.getTypeArgument(resolver.createKSTypeReferenceFromKSType(resolved), argument.variance)
                }
            }
        })
    }

    private fun KSType.nullable(): Boolean? =
        when (nullability) {
            Nullability.NULLABLE -> true
            Nullability.NOT_NULL -> false
            Nullability.PLATFORM -> null
        }

    @OptIn(KspExperimental::class)
    private fun canonicalName(declaration: KSDeclaration): String {
        val kotlinName = declaration.qualifiedName ?: return declaration.simpleName.asString()
        return (resolver.mapKotlinNameToJava(kotlinName) ?: kotlinName).asString()
    }

    private fun builtin(qualifiedName: String): KSType? =
        resolver.getClassDeclarationByName(resolver.getKSNameFromString(qualifiedName))?.asStarProjectedType()

    private fun KSFunctionDeclaration.returnTypeFor(receiver: KSType?): KSType? =
        when {
            receiver != null -> asMemberOf(receiver).returnType
            else -> returnType?.resolve()
        }

    private fun KSClassDeclaration.recordComponents(receiver: KSType?): List<PropertyProjection> {
        if (origin != Origin.JAVA && origin != Origin.JAVA_LIB) return emptyList()
        if (superTypes.none { it.resolve().declaration.qualifiedName?.asString() == "java.lang.Record" }) return emptyList()

        val name = qualifiedName?.asString() ?: simpleName.asString()
        val constructor = primaryConstructor
            ?: getConstructors().firstOrNull { it.origin == Origin.SYNTHETIC }
            ?: throw UnsupportedRecordException(name)

        val accessors =
            getDeclaredFunctions()
                .filter { it.parameters.isEmpty() && Modifier.JAVA_STATIC !in it.modifiers }
                .associateBy { it.simpleName }

        return constructor.parameters.map { component ->
            val accessor = accessors[component.name] ?: throw UnsupportedRecordException(name)
            val type = accessor.returnTypeFor(receiver) ?: throw UnsupportedRecordException(name)
            PropertyProjection(
                name = accessor.simpleName.asString(),
                type = resolve(type),
                accessor = Accessor.RECORD_COMPONENT,
                nullable = type.nullable(),
                visibility = MemberVisibility.PUBLIC,
                transient = false,
                source = accessor,
                annotations = KspAnnotations(listOf(accessor, component)),
            )
        }
    }

    private inner class Definition(
        private val type: KSType,
        generics: List<ClassDefinition>,
        structureType: StructureType = DEFAULT,
        primitiveName: String? = null,
        fullName: String = canonicalName(type.declaration),
    ) : ClassDefinition(
        simpleName = fullName.substringAfterLast('.'),
        fullName = fullName,
        generics = generics,
        structureType = structureType,
        primitiveName = primitiveName,
    ) {

        override val nullable: Boolean? = type.nullable()

        private val declaration: KSClassDeclaration?
            get() = type.declaration as? KSClassDeclaration

        @InternalIntrospectionApi
        override val source: Any
            get() = type

        override fun isEnum(): Boolean =
            declaration?.classKind == ClassKind.ENUM_CLASS

        override fun getEnumConstants(): List<EnumConstant> =
            declaration
                ?.takeIf { it.classKind == ClassKind.ENUM_CLASS }
                ?.declarations
                ?.filterIsInstance<KSClassDeclaration>()
                ?.filter { it.classKind == ClassKind.ENUM_ENTRY }
                ?.map {
                    EnumConstant(
                        name = it.simpleName.asString(),
                        annotations = KspAnnotations(elements = listOf(it)),
                    )
                }
                ?.toList()
                .orEmpty()

        override fun getAnnotations(): AnnotationSet =
            KspAnnotations(declaration)

        @OptIn(KspExperimental::class)
        override fun getProperties(): List<PropertyProjection> {
            val declaration = declaration ?: return emptyList()
            val receiver = when {
                type.arguments.all { it.type == null } && type.arguments.isNotEmpty() -> null
                else -> type.makeNotNullable()
            }

            fun getterName(name: String, type: KSType, origin: Origin?): String {
                val kotlinBoolean = (origin == Origin.KOTLIN || origin == Origin.KOTLIN_LIB) &&
                    type.declaration.qualifiedName?.asString() == "kotlin.Boolean"
                return propertyName(getterName = name, kotlinBoolean = kotlinBoolean)
            }

            val valueField = when {
                Modifier.VALUE in declaration.modifiers -> declaration.primaryConstructor?.parameters?.singleOrNull()?.name
                else -> null
            }
            val singleton = declaration.classKind == ClassKind.OBJECT && !declaration.isCompanionObject

            fun KSAnnotated.isGetter(name: String): Boolean =
                isGetterName(name) || annotations.any { it.qualifiedName() == FLUENT_ACCESSOR_ANNOTATION }

            fun KSAnnotated.isStaticGetter(): Boolean =
                singleton && annotations.any { it.qualifiedName() == "kotlin.jvm.JvmStatic" }

            val properties =
                declaration
                    .getAllProperties()
                    .filter { it.extensionReceiver == null }
                    .filterNot { Modifier.CONST in it.modifiers || Modifier.JAVA_STATIC in it.modifiers }
                    .filterNot { it.isStaticGetter() || it.getter?.isStaticGetter() == true }
                    .filter { property ->
                        property.simpleName == valueField ||
                            property.getVisibility() !in setOf(KspVisibility.PRIVATE, KspVisibility.LOCAL)
                    }
                    .mapNotNull { property ->
                        val propertyType = when {
                            receiver != null -> property.asMemberOf(receiver)
                            else -> property.type.resolve()
                        }
                        val field = when {
                            property.simpleName == valueField -> true
                            property.parentDeclaration?.origin in setOf(Origin.JAVA, Origin.JAVA_LIB) -> property.getter == null
                            else -> property.annotations.any { it.qualifiedName() == "kotlin.jvm.JvmField" }
                        }
                        if (field && declaration.classKind == ClassKind.OBJECT) return@mapNotNull null

                        val getter = property.getter
                        val jvmName =
                            getter
                                ?.annotations
                                ?.firstOrNull { it.qualifiedName() == "kotlin.jvm.JvmName" }
                                ?.arguments?.first()?.value as? String
                        if (jvmName != null && !getter.isGetter(jvmName)) return@mapNotNull null

                        PropertyProjection(
                            name = when {
                                jvmName != null -> getterName(jvmName, propertyType, property.origin)
                                else -> property.simpleName.asString()
                            },
                            type = resolve(propertyType),
                            accessor = when {
                                field -> Accessor.FIELD
                                else -> Accessor.GETTER
                            },
                            nullable = propertyType.nullable(),
                            visibility = visibilityOf(property.getVisibility()),
                            transient = Modifier.JAVA_TRANSIENT in property.modifiers,
                            source = property,
                            annotations = KspAnnotations(elements = listOfNotNull(property, getter)),
                        )
                    }
                    .toList()

            val components = declaration.recordComponents(receiver)
            val componentNames = components.map { it.name }
            val getters =
                declaration
                    .getAllFunctions()
                    .filter { it.getVisibility() != KspVisibility.PRIVATE || it.parentDeclaration == declaration }
                    .filter { Modifier.SUSPEND !in it.modifiers && Modifier.JAVA_STATIC !in it.modifiers }
                    .filter { it.parameters.isEmpty() && it.extensionReceiver == null }
                    .filterNot { it.isStaticGetter() }
                    .mapNotNull { function ->
                        val name = resolver.getJvmName(function) ?: function.simpleName.asString()
                        if (name in componentNames || !function.isGetter(name)) return@mapNotNull null
                        val returnType = function.returnTypeFor(receiver) ?: return@mapNotNull null
                        if (returnType.declaration.qualifiedName?.asString() == "kotlin.Unit" && !returnType.isMarkedNullable) {
                            return@mapNotNull null
                        }

                        val propertyName = getterName(name, returnType, function.parentDeclaration?.origin)
                        if (propertyName in componentNames) return@mapNotNull null
                        PropertyProjection(
                            name = propertyName,
                            type = resolve(returnType),
                            accessor = Accessor.GETTER,
                            nullable = returnType.nullable(),
                            visibility = visibilityOf(function.getVisibility()),
                            transient = false,
                            source = function,
                            annotations = KspAnnotations(function),
                        )
                    }
                    .toList()

            return components + properties + getters
        }
    }

    private inner class KspAnnotations(private val elements: List<KSAnnotated>) : AnnotationSet {

        constructor(element: KSAnnotated?) : this(listOfNotNull(element))

        private fun annotations(): List<KSAnnotation> =
            elements.flatMap { element ->
                element.annotations.toList() + inheritedAnnotations(element)
            }

        private fun inheritedAnnotations(element: KSAnnotated): List<KSAnnotation> {
            val declaration = element as? KSClassDeclaration ?: return emptyList()
            return generateSequence(declaration) { current -> current.superclass() }
                .drop(1)
                .flatMap { superclass -> superclass.annotations.filter { it.isInherited() }.toList() }
                .toList()
        }

        private fun KSClassDeclaration.superclass(): KSClassDeclaration? =
            superTypes
                .mapNotNull { it.resolve().declaration as? KSClassDeclaration }
                .firstOrNull { it.classKind == ClassKind.CLASS }

        private fun KSAnnotation.isInherited(): Boolean =
            annotationType
                .resolve()
                .declaration
                .annotations
                .any { it.qualifiedName() == Inherited::class.java.name }

        override fun contains(simpleName: String): Boolean =
            annotations().any { it.shortName.asString() == simpleName }

        override fun find(type: Class<out Annotation>): AnnotationProjection? =
            annotations()
                .firstOrNull { it.named(type) }
                ?.let { KspAnnotationProjection(it) }

        override fun findAll(type: Class<out Annotation>): List<AnnotationProjection> {
            val direct =
                annotations()
                    .filter { it.named(type) }
                    .map { KspAnnotationProjection(it) }

            return direct + repeatedAnnotations(type)
        }

        override fun all(): List<AnnotationProjection> =
            annotations()
                .distinctBy { it.annotationType.resolve().declaration }
                .map { KspAnnotationProjection(it) }
    }

    private inner class KspAnnotationProjection(private val annotation: KSAnnotation) : AnnotationProjection {

        override val simpleName: String
            get() = annotation.shortName.asString()

        override val metadata: AnnotationSet
            get() = KspAnnotations(annotation.annotationType.resolve().declaration)

        override val values: Map<String, Any?>
            get() = argumentValues(annotation)

    }

    private fun argumentValues(annotation: KSAnnotation): Map<String, Any?> =
        annotation.arguments.mapNotNull { argument ->
            argument.name?.asString()?.let { it to normalize(argument.value) }
        }.toMap()

    private fun normalize(value: Any?): Any? =
        when (value) {
            is KSType -> resolve(value, classLiteral = true)
            is KSAnnotation -> argumentValues(value)
            is List<*> -> value.map { normalize(it) }
            is KSDeclaration -> value.simpleName.asString()
            else -> value
        }

    private fun visibilityOf(visibility: KspVisibility): MemberVisibility =
        when (visibility) {
            KspVisibility.PUBLIC, KspVisibility.INTERNAL -> MemberVisibility.PUBLIC
            KspVisibility.PROTECTED -> MemberVisibility.PROTECTED
            KspVisibility.PRIVATE, KspVisibility.LOCAL -> MemberVisibility.PRIVATE
            else -> MemberVisibility.PACKAGE_PRIVATE
        }
}
