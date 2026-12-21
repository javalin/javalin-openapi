package io.javalin.introspection.test

import io.javalin.introspection.Accessor
import io.javalin.introspection.AnnotationSet
import io.javalin.introspection.ClassDefinition
import io.javalin.introspection.MemberVisibility
import io.javalin.introspection.StructureType
import io.javalin.introspection.runtime.ReflectionTypeIntrospector
import io.javalin.introspection.test.sub.PackagePrivateBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import kotlin.reflect.KClass

class IntrospectionParityTest {

    private val runtime = ReflectionTypeIntrospector()

    private fun assertParity(type: KClass<*>) {
        val runtimeShape = runtime.introspect(type.java).toShape()
        val processedShape = AnnotationProcessing.introspect(type) { it.toShape() }
        assertThat(processedShape).isEqualTo(runtimeShape)
    }

    private fun <T> assertAnnotationParity(type: KClass<*>, expected: T, read: (AnnotationSet) -> T) {
        val runtimeValue = read(runtime.introspect(type.java).getAnnotations())
        val processedValue = AnnotationProcessing.introspect(type) { read(it.getAnnotations()) }
        val kspValue = SymbolProcessing.introspect(type) { read(it.getAnnotations()) }

        assertThat(runtimeValue).isEqualTo(expected)
        assertThat(processedValue).isEqualTo(expected)
        assertThat(kspValue).isEqualTo(expected)
    }

    @Test
    fun `scalar, collection, map and nested members match across backends`() = assertParity(Account::class)

    @Test
    fun `plain object members match across backends`() = assertParity(Address::class)

    @Test
    fun `enum constants match across backends`() = assertParity(Color::class)

    @Test
    fun `inherited getters and private superclass fields match across backends`() = assertParity(Derived::class)

    @Test
    fun `record components match across backends`() = assertParity(Point::class)

    @Test
    fun `bounded type variables resolve to their bound across backends`() = assertParity(Bounded::class)

    @Test
    fun `cross-package inherited fields match across backends`() = assertParity(CrossPackageChild::class)

    @Test
    fun `transient fields are flagged on both backends`() {
        assertParity(WithTransient::class)
        val transientByName = runtime.introspect(WithTransient::class.java).getProperties()
            .filter { it.accessor == Accessor.FIELD }
            .associate { it.name to it.transient }
        assertThat(transientByName.getValue("skipped")).isTrue()
        assertThat(transientByName.getValue("kept")).isFalse()
    }

    @Test
    fun `getter detection excludes get-or-is lookalikes on both backends`() {
        assertParity(Tricky::class)
        val names = runtime.introspect(Tricky::class.java).getProperties().map { it.name }
        assertThat(names).contains("name").doesNotContain("issue", "getaway", "result")
    }

    @Test
    fun `property-level annotations resolve identically across backends`() {
        val runtimeMarked = runtime.introspect(Annotated::class.java).getProperties()
            .filter { it.accessor == Accessor.GETTER }
            .associate { it.name to it.annotations.contains("Marker") }
        val processedMarked = AnnotationProcessing.introspect(Annotated::class) {
            it.getProperties().filter { p -> p.accessor == Accessor.GETTER }
                .associate { p -> p.name to p.annotations.contains("Marker") }
        }
        assertThat(processedMarked).isEqualTo(runtimeMarked)
        assertThat(runtimeMarked.getValue("tagged")).isTrue()
        assertThat(runtimeMarked.getValue("plain")).isFalse()
    }

    @Test
    fun `annotation enumeration with meta-annotations matches across backends`() {
        assertAnnotationParity(Scanned::class, "Tagged" to "x") { annotations ->
            val tagged = annotations.all().first { it.metadata.contains("MetaMarker") }
            tagged.simpleName to tagged["label"].asString()
        }
    }

    @Test
    fun `repeatable annotations enumerate identically across backends`() {
        assertAnnotationParity(Noted::class, listOf("a", "b")) { annotations ->
            annotations.findAll(Note::class.java).map { it["value"].asString() }
        }
    }

    @Test
    fun `nested annotation members normalize to maps identically across backends`() {
        assertAnnotationParity(Wrapped::class, mapOf("note" to "x")) { annotations ->
            annotations.find(Outer::class.java)?.get("meta")?.asMap()
        }
    }

    @Test
    fun `Class-valued annotation members resolve identically across backends`() {
        val address = Address::class.java.name
        val expected = address to listOf(address, Color::class.java.name)
        assertAnnotationParity(Holder::class, expected) { annotations ->
            assertThat(annotations.contains("Ref")).isTrue()
            val ref = annotations.find(Ref::class.java)?.get("value")?.asClassDefinition()
            val refs = annotations.find(Refs::class.java)?.get("value")?.asClassDefinitions().orEmpty()
            ref?.fullName to refs.map { it.fullName }
        }
    }

    @Test
    fun `primitive array annotation members normalize identically across backends`() {
        assertAnnotationParity(Flagged::class, listOf(1, 2, 3)) { annotations ->
            annotations.find(Flags::class.java)?.get("ints")?.asList()
        }
    }

    @Test
    fun `KSP getter types and structures match reflection`() {
        fun getters(type: ClassDefinition) =
            type
                .getProperties()
                .filter { it.accessor == Accessor.GETTER }
                .associate { it.name to (it.type.fullName to it.type.structureType) }

        val runtimeProperties = getters(runtime.introspect(Account::class.java))
        val kspProperties = SymbolProcessing.introspect(Account::class, ::getters)
        assertThat(kspProperties).isEqualTo(runtimeProperties).containsAllEntriesOf(
            mapOf(
                "id" to ("java.lang.String" to StructureType.DEFAULT),
                "age" to ("java.lang.Integer" to StructureType.DEFAULT),
                "color" to (Color::class.java.name to StructureType.DEFAULT),
                "address" to (Address::class.java.name to StructureType.DEFAULT),
                "tags" to ("java.util.List" to StructureType.ARRAY),
                "meta" to ("java.util.Map" to StructureType.DICTIONARY),
            )
        )
    }

    @Test
    fun `KSP collapses each property to a single getter where the JVM backends split field and getter`() {
        val kspProperties = SymbolProcessing.introspect(Address::class) { definition ->
            val properties = definition.getProperties()
            assertThat(properties.map { it.accessor }).containsExactly(Accessor.GETTER, Accessor.GETTER)
            properties.associate { it.name to it.type.fullName }
        }

        val runtimeProperties = runtime.introspect(Address::class.java).getProperties()
        val runtimeGetters =
            runtimeProperties
                .filter { it.accessor == Accessor.GETTER }
                .associate { it.name to it.type.fullName }

        assertThat(runtimeProperties.map { it.accessor }).containsOnly(Accessor.GETTER, Accessor.FIELD)
        assertThat(kspProperties).isEqualTo(runtimeGetters).isEqualTo(mapOf("city" to "java.lang.String", "zip" to "java.lang.String"))
    }

    @Test
    fun `KSP enum constants match reflection`() {
        val runtimeConstants = runtime.introspect(Color::class.java).getEnumConstants().map { it.name }
        val kspConstants = SymbolProcessing.introspect(Color::class) { color ->
            assertThat(color.isEnum()).isTrue()
            color.getEnumConstants().map { it.name }
        }
        assertThat(kspConstants).isEqualTo(runtimeConstants).containsExactly("RED", "GREEN")
    }

    @Test
    fun `self-bounded type variables do not recurse forever across backends`() {
        fun childType(definition: ClassDefinition): Pair<String, List<String>> {
            val child = definition.getProperties().first { it.name == "child" }.type
            return child.fullName to child.generics.map { it.fullName }
        }

        val runtimeChild = childType(runtime.introspect(SelfBounded::class.java))
        val processedChild = AnnotationProcessing.introspect(SelfBounded::class) { childType(it) }
        val kspChild = SymbolProcessing.introspect(SelfBounded::class) { childType(it) }

        assertThat(processedChild).isEqualTo(runtimeChild)
        assertThat(kspChild.first).isEqualTo(SelfBounded::class.java.name)
        assertThat(kspChild.second).containsExactly(Any::class.java.name)
    }

    @Test
    fun `nested annotation classes can be found by class across backends`() {
        assertAnnotationParity(NestedAnnotated::class, "nested") { annotations ->
            annotations.find(AnnotationContainer.Nested::class.java)?.get("value")?.asString()
        }
    }
}

private data class TypeShape(
    val fullName: String,
    val simpleName: String,
    val structure: StructureType,
    val isEnum: Boolean,
    val enumConstants: List<String>,
    val properties: List<PropertyShape>,
)

private data class PropertyShape(
    val name: String,
    val typeFullName: String,
    val typeStructure: StructureType,
    val typeGenerics: List<String>,
    val accessor: Accessor,
    val nullable: Boolean?,
    val visibility: MemberVisibility,
    val transient: Boolean,
)

private fun ClassDefinition.toShape(): TypeShape =
    TypeShape(
        fullName = fullName,
        simpleName = simpleName,
        structure = structureType,
        isEnum = isEnum(),
        enumConstants = getEnumConstants().map { it.name }.sorted(),
        properties = if (isEnum()) emptyList() else getProperties()
            .map { property ->
                PropertyShape(
                    name = property.name,
                    typeFullName = property.type.fullName,
                    typeStructure = property.type.structureType,
                    typeGenerics = property.type.generics.map { it.fullName },
                    accessor = property.accessor,
                    nullable = property.nullable,
                    visibility = property.visibility,
                    transient = property.transient,
                )
            }
            .sortedBy { "${it.accessor}:${it.name}" },
    )

open class Address(val city: String, val zip: String)

enum class Color { RED, GREEN }

class Box<T>(val value: T)

class Bounded<T : Address>(val value: T, val many: List<T>)

@JvmRecord
data class Point(val x: Int, val label: String, val tags: List<String>)

class Account(
    val id: String,
    val age: Int,
    val color: Color,
    val address: Address?,
    val tags: List<String>,
    val meta: Map<String, Int>,
    val bounded: Box<out Number>,
)

open class Base(val baseField: String) {
    val computed: String get() = ""
    protected val secret: String get() = ""
}

class Derived(val own: String) : Base("")

class CrossPackageChild : PackagePrivateBase()

class WithTransient(@Transient val skipped: String, val kept: String)

class Tricky {
    fun getName(): String = ""
    fun issue(): String = ""
    fun getaway(): String = ""
    fun getResult() {}
}

annotation class Marker

class Annotated(@get:Marker val tagged: String, val plain: String)

annotation class Meta(val note: String)

annotation class Outer(val meta: Meta)

@Outer(Meta("x"))
class Wrapped

annotation class MetaMarker

@MetaMarker
annotation class Tagged(val label: String)

@Tagged("x")
class Scanned

annotation class Flags(val ints: IntArray)

@Flags(ints = [1, 2, 3])
class Flagged

annotation class Ref(val value: KClass<*>)

annotation class Refs(vararg val value: KClass<*>)

@Ref(Address::class)
@Refs(Address::class, Color::class)
class Holder

class SelfBounded<T : SelfBounded<T>>(val child: T?)

class AnnotationContainer {
    annotation class Nested(val value: String)
}

@AnnotationContainer.Nested("nested")
class NestedAnnotated
