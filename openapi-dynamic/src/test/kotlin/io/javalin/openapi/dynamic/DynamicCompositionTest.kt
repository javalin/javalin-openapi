package io.javalin.openapi.dynamic

import com.fasterxml.jackson.databind.JsonNode
import io.javalin.openapi.Discriminator
import io.javalin.openapi.DiscriminatorProperty
import io.javalin.openapi.MappedClass
import io.javalin.openapi.OneOf
import io.javalin.openapi.experimental.processor.shared.jsonMapper
import io.javalin.openapi.schema.OpenApiSchemaBuilder
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class DynamicCompositionTest {

    private val schemaContext = ReflectionSchemaContext()

    private fun propertiesOf(type: Class<*>): JsonNode =
        schemaContext.componentSchema(schemaContext.introspect(type)).json.path("properties")

    private fun schemaOf(type: Class<*>): JsonNode =
        schemaContext.componentSchema(schemaContext.introspect(type)).json

    @OneOf(
        Circle::class,
        discriminator = Discriminator(
            property = DiscriminatorProperty(name = "kind", type = String::class, injectInMappings = true),
            mapping = [MappedClass(value = Circle::class, name = "circle")],
        ),
    )
    private interface Figure

    private class Circle(val radius: Int) : Figure

    @Test
    fun `a later resolution pass can add a discriminator to an existing component`() {
        val schema = OpenApiSchemaBuilder()
        for (type in listOf(Circle::class.java, Figure::class.java, Circle::class.java)) {
            schema.addComponentSchema("Owner", schemaContext.inlineSchema(type))
            schema.resolveComponentReferences(schemaContext::componentSchema)
        }
        val circle = jsonMapper.readTree(schema.toJson()).at("/components/schemas/Circle")
        assertThat(circle.at("/properties/kind/type").asText()).isEqualTo("string")
        assertThat(circle.path("required").map { it.asText() }).containsExactlyInAnyOrder("radius", "kind")
    }

    private class Page<T>(val data: T)
    private class Pages(val ordered: Page<List<String>>, val unique: Page<Set<String>>)

    @Test
    fun `generic components distinguish collection types`() {
        val schema = OpenApiSchemaBuilder()
        schema.addComponentSchema("Pages", schemaContext.componentSchema(schemaContext.introspect(Pages::class.java)))
        schema.resolveComponentReferences(schemaContext::componentSchema)
        val components = jsonMapper.readTree(schema.toJson()).at("/components/schemas")
        assertThat(components.has("Page_List_String")).isTrue()
        assertThat(components.has("Page_Set_String")).isTrue()
    }

    @Test
    fun `emits oneOf with refs for composition annotations`() {
        val refs = propertiesOf(Shape::class.java)
            .path("animal")
            .path("oneOf")
            .map { it.path($$"$ref").asText() }
        assertThat(refs).containsExactlyInAnyOrder(
            "#/components/schemas/Dog",
            "#/components/schemas/Cat",
        )
    }

    @Test
    fun `omits an empty composition instead of emitting an invalid oneOf`() {
        assertThat(propertiesOf(Shape::class.java).path("empty").has("oneOf")).isFalse()
    }

    @Test
    fun `applies number validations`() {
        val score = propertiesOf(Validated::class.java).path("score")
        assertThat(score.path("minimum").asInt()).isEqualTo(1)
        assertThat(score.path("maximum").asInt()).isEqualTo(10)
    }

    @Test
    fun `applies the OpenApiPropertyType redirect`() {
        assertThat(propertiesOf(Validated::class.java).path("redirected").path("type").asText()).isEqualTo("string")
    }

    @Test
    fun `keeps primitive redirects required`() {
        val schema = schemaOf(Validated::class.java)

        assertThat(schema.path("properties").path("createdAt").path("type").asText()).isEqualTo("integer")
        assertThat(schema.path("required").map { it.asText() }).contains("createdAt")
    }
}
