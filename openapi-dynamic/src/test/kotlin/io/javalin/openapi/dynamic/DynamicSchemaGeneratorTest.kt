package io.javalin.openapi.dynamic

import com.fasterxml.jackson.databind.JsonNode
import io.javalin.openapi.experimental.processor.shared.jsonMapper
import io.javalin.openapi.schema.OpenApiSchemaBuilder
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class DynamicSchemaGeneratorTest {

    private val schemaContext = ReflectionSchemaContext()

    private fun JsonNode.ref(): String = path($$"$ref").asText()
    private fun JsonNode.stringArray(): List<String> = map { it.asText() }

    private fun accountDocument(): JsonNode {
        val builder = OpenApiSchemaBuilder().openApiVersion("3.1.0")
        builder.path("/account").operation("get") {
            responses {
                response("200") {
                    description("OK")
                    content {
                        mediaType("application/json") {
                            schema(schemaContext.inlineSchema(Account::class.java))
                        }
                    }
                }
            }
        }
        builder.resolveComponentReferences { type -> schemaContext.componentSchema(type) }
        return jsonMapper.readTree(builder.toJson())
    }

    private fun accountSchema(): JsonNode =
        accountDocument()
            .path("components")
            .path("schemas")
            .path("Account")

    private fun accountProperties(): JsonNode =
        accountSchema().path("properties")

    private fun scoreDocument(minimum: Int? = null): OpenApiSchemaBuilder {
        val type = schemaContext.introspect(Validated::class.java)
        val schema = schemaContext.componentSchema(type)
        if (minimum != null) schema.json.withObject("/properties/score").put("minimum", minimum)

        val original = OpenApiSchemaBuilder()
        original.addComponentSchema("Validated", schema)
        val document = OpenApiSchemaBuilder.fromJson(original.toJson())
        document.path("/score").operation("post") {
            requestBody {
                content {
                    mediaType("application/json") { schema(schemaContext.inlineSchema(Validated::class.java)) }
                }
            }
        }
        return document
    }

    @Test
    fun `reusing a component after a JSON round trip preserves numeric constraints`() {
        val document = scoreDocument()
        document.resolveComponentReferences(schemaContext::componentSchema)

        val schema = jsonMapper.readTree(document.toJson()).at("/components/schemas/Validated")
        assertThat(schema.at("/properties/score/minimum").asInt()).isEqualTo(1)
    }

    @Test
    fun `a different numeric constraint is a component collision`() {
        val document = scoreDocument(minimum = 2)
        assertThatThrownBy { document.resolveComponentReferences(schemaContext::componentSchema) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("Validated")
    }

    @Test
    fun `discovers component schemas reachable from an account response`() {
        val schemas = accountDocument().path("components").path("schemas")

        assertThat(schemas.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("Account", "Address", "Role")
    }

    @Test
    fun `references the account component from a response`() {
        val document = accountDocument()

        assertThat(
            document.path("paths").path("/account").path("get")
                .path("responses").path("200").path("content")
                .path("application/json").path("schema").ref()
        ).isEqualTo("#/components/schemas/Account")
    }

    @Test
    fun `renders the account component with primitive property types`() {
        val account = accountSchema()
        val properties = account.path("properties")

        assertThat(account.path("type").asText()).isEqualTo("object")
        assertThat(properties.path("id").path("type").asText()).isEqualTo("string")
        assertThat(properties.path("age").path("type").asText()).isEqualTo("integer")
        assertThat(properties.path("age").path("format").asText()).isEqualTo("int32")
    }

    @Test
    fun `references object component properties`() {
        val properties = accountProperties()

        assertThat(properties.path("address").ref()).isEqualTo("#/components/schemas/Address")
    }

    @Test
    fun `references enum component properties`() {
        val properties = accountProperties()

        assertThat(properties.path("role").ref()).isEqualTo("#/components/schemas/Role")
    }

    @Test
    fun `renders object components`() {
        val schemas = accountDocument().path("components").path("schemas")

        val address = schemas.path("Address")
        assertThat(address.path("type").asText()).isEqualTo("object")
        assertThat(address.path("properties").fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("city", "zip")
    }

    @Test
    fun `renders enum components`() {
        val schemas = accountDocument().path("components").path("schemas")

        val role = schemas.path("Role")
        assertThat(role.path("type").asText()).isEqualTo("string")
        assertThat(role.path("enum").stringArray()).containsExactly("ADMIN", "regular_user")
    }
}
