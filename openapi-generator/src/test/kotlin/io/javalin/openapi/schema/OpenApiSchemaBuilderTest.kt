package io.javalin.openapi.schema

import com.fasterxml.jackson.databind.JsonNode
import io.javalin.openapi.OpenApiExampleProperty
import io.javalin.openapi.experimental.CustomProperty
import io.javalin.openapi.experimental.OpenApiType
import io.javalin.openapi.experimental.processor.generators.ResultScheme
import io.javalin.openapi.experimental.processor.shared.createArrayNode
import io.javalin.openapi.experimental.processor.shared.createObjectNode
import io.javalin.openapi.experimental.processor.shared.jsonMapper
import net.javacrumbs.jsonunit.assertj.JsonAssertions.json
import net.javacrumbs.jsonunit.assertj.assertThatJson
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

internal class OpenApiSchemaBuilderTest {

    private fun builder(): OpenApiSchemaBuilder =
        OpenApiSchemaBuilder()
            .openApiVersion("3.1.0")
            .info { it.title("").version("") }

    @Nested
    inner class DocumentStructure {

        @Test
        fun `should build minimal document`() {
            val json = OpenApiSchemaBuilder()
                .openApiVersion("3.1.0")
                .info { it.title("My API").version("1.0") }
                .toJson()

            assertThatJson(json)
                .isObject
                .containsEntry("openapi", "3.1.0")
                .containsEntry("info", json("""{ "title": "My API", "version": "1.0" }"""))
                .containsEntry("paths", json("{}"))
                .containsEntry("components", json("""{ "schemas": {} }"""))
        }

        @Test
        fun `should build info with partial fields`() {
            val json = OpenApiSchemaBuilder()
                .openApiVersion("3.1.0")
                .info { it.title("API") }
                .toJson()

            assertThatJson(json).inPath("$.info").isObject
                .containsEntry("title", "API")
        }

        @Test
        fun `should fill missing required info fields`() {
            val json = OpenApiSchemaBuilder()
                .openApiVersion("3.1.0")
                .info { it.title("API") }
                .ensureInfo(version = "1.0")
                .toJson()

            assertThatJson(json)
                .inPath("$.info")
                .isEqualTo(json("""{ "title": "API", "version": "1.0" }"""))
        }

        @Test
        fun `should merge info across multiple calls`() {
            val json = OpenApiSchemaBuilder()
                .openApiVersion("3.1.0")
                .info { it.title("Original Title").version("1.0") }
                .info { it.title("Updated Title").description("API Description") }
                .toJson()

            assertThatJson(json).inPath("$.info").isObject
                .containsEntry("title", "Updated Title")
                .containsEntry("version", "1.0")
                .containsEntry("description", "API Description")
        }

        @Test
        fun `should add servers`() {
            val json = builder()
                .server { it.url("https://api.example.com").description("Production") }
                .server { it.url("https://staging.example.com") }
                .toJson()

            assertThatJson(json).inPath("$.servers").isArray.hasSize(2)
            assertThatJson(json).inPath("$.servers[0]").isObject
                .containsEntry("url", "https://api.example.com")
                .containsEntry("description", "Production")
        }

        @Test
        fun `should produce compact json`() {
            val compact = OpenApiSchemaBuilder()
                .openApiVersion("3.1.0")
                .info { it.title("API").version("1.0") }
                .toCompactJson()

            assert(!compact.contains("\n"))
            assertThatJson(compact).isObject.containsEntry("openapi", "3.1.0")
        }
    }

    @Nested
    inner class SecurityConfiguration {

        @Test
        fun `should add security schemes via convenience methods`() {
            val json = builder()
                .withBasicAuth()
                .withBearerAuth()
                .toJson()

            assertThatJson(json).inPath("$.components.securitySchemes.BasicAuth").isObject
                .containsEntry("type", "http")
                .containsEntry("scheme", "basic")
            assertThatJson(json).inPath("$.components.securitySchemes.BearerAuth").isObject
                .containsEntry("type", "http")
                .containsEntry("scheme", "bearer")
        }

        @Test
        fun `should add API key auth with defaults`() {
            val json = builder().withApiKeyAuth().toJson()

            assertThatJson(json).inPath("$.components.securitySchemes.ApiKeyAuth").isObject
                .containsEntry("type", "apiKey")
                .containsEntry("name", "X-API-Key")
                .containsEntry("in", "header")
        }

        @Test
        fun `should add cookie auth with defaults`() {
            val json = builder().withCookieAuth().toJson()

            assertThatJson(json).inPath("$.components.securitySchemes.CookieAuth").isObject
                .containsEntry("type", "apiKey")
                .containsEntry("name", "JSESSIONID")
                .containsEntry("in", "cookie")
        }

        @Test
        fun `should add OpenID auth`() {
            val json = builder().withOpenID("OpenID", "https://example.com/.well-known/openid-configuration").toJson()

            assertThatJson(json).inPath("$.components.securitySchemes.OpenID").isObject
                .containsEntry("type", "openIdConnect")
                .containsEntry("openIdConnectUrl", "https://example.com/.well-known/openid-configuration")
        }

        @Test
        fun `should add OAuth2 auth`() {
            val json = builder().withOAuth2("OAuth2", "OAuth2 authentication").toJson()

            assertThatJson(json).inPath("$.components.securitySchemes.OAuth2").isObject
                .containsEntry("type", "oauth2")
                .containsEntry("description", "OAuth2 authentication")
        }

        @Test
        fun `should add global security`() {
            val json = builder()
                .withGlobalSecurity("BearerAuth")
                .withGlobalSecurity("OAuth2") { it.withScope("read").withScope("write") }
                .toJson()

            assertThatJson(json).inPath("$.security").isArray.hasSize(2)
            assertThatJson(json).inPath("$.security[0]").isObject.containsEntry("BearerAuth", json("[]"))
            assertThatJson(json).inPath("$.security[1]").isObject.containsEntry("OAuth2", json("""["read", "write"]"""))
        }

        @Test
        fun `should build operation-level security requirements`() {
            val schema = builder()
            schema.path("/secure").operation("get") {
                security {
                    securityRequirement("BearerAuth")
                    securityRequirement("OAuth2", "read", "write")
                }
            }

            val json = schema.toJson()

            assertThatJson(json).inPath("$.paths['/secure'].get.security").isArray.hasSize(2)
            assertThatJson(json).inPath("$.paths['/secure'].get.security[0]").isObject.containsEntry("BearerAuth", json("[]"))
            assertThatJson(json).inPath("$.paths['/secure'].get.security[1]").isObject.containsEntry("OAuth2", json("""["read", "write"]"""))
        }
    }

    @Nested
    inner class Operations {

        @Test
        fun `should build path with operation`() {
            val schema = builder()
            schema.path("/users").operation("get") {
                tags("users", "admin")
                summary("Get all users")
                description("Returns a list of users")
                operationId("getUsers")
            }

            val json = schema.toJson()

            assertThatJson(json).inPath("$.paths['/users'].get").isObject
                .containsEntry("tags", json("""["users", "admin"]"""))
                .containsEntry("summary", "Get all users")
                .containsEntry("description", "Returns a list of users")
                .containsEntry("operationId", "getUsers")
                .containsEntry("responses", json("{}"))
                .doesNotContainKey("deprecated")
                .doesNotContainKey("parameters")
                .doesNotContainKey("security")
        }

        @Test
        fun `should omit null summary and description`() {
            val schema = builder()
            schema.path("/test").operation("get") {
                summary(null)
                description(null)
                operationId(null)
            }

            assertThatJson(schema.toJson()).inPath("$.paths['/test'].get").isObject
                .doesNotContainKey("summary")
                .doesNotContainKey("description")
                .doesNotContainKey("operationId")
        }

        @Test
        fun `should preserve field ordering in operation`() {
            val schema = builder()
            schema.path("/test").operation("get") {
                tags("test")
                summary("Test")
                description("Desc")
                operationId("testOp")
                deprecated(true)
                security { securityRequirement("auth") }
            }

            assertThatJson(schema.toJson()).inPath("$.paths['/test'].get").isObject
                .containsKeys("tags", "summary", "description", "operationId", "responses", "deprecated", "security")
        }

        @Test
        fun `should support multiple methods on same path`() {
            val schema = builder()
            val path = schema.path("/users")
            path.operation("get") { summary("List users") }
            path.operation("post") { summary("Create user") }

            val json = schema.toJson()

            assertThatJson(json).inPath("$.paths['/users'].get.summary").isEqualTo("List users")
            assertThatJson(json).inPath("$.paths['/users'].post.summary").isEqualTo("Create user")
        }
    }

    @Nested
    inner class RequestInput {

        @Test
        fun `should build parameters`() {
            val schema = builder()
            schema.path("/users").operation("get") {
                parameters {
                    parameter(
                        name = "limit", location = "query",
                        description = "Max results", required = false, deprecated = false, allowEmptyValue = false,
                    ) { type("integer") }
                }
            }

            val json = schema.toJson()

            assertThatJson(json).inPath("$.paths['/users'].get.parameters[0]").isObject
                .containsEntry("name", "limit")
                .containsEntry("in", "query")
                .containsEntry("description", "Max results")
                .doesNotContainKey("required")
                .doesNotContainKey("deprecated")
                .doesNotContainKey("allowEmptyValue")
            assertThatJson(json).inPath("$.paths['/users'].get.parameters[0].schema").isObject
                .containsEntry("type", "integer")
        }

        @Test
        fun `should build parameter with example`() {
            val schema = builder()
            schema.path("/test").operation("get") {
                parameters {
                    parameter(name = "q", location = "query", example = "test-value") { type("string") }
                }
            }

            assertThatJson(schema.toJson()).inPath("$.paths['/test'].get.parameters[0]").isObject
                .containsEntry("example", "test-value")
            assertThatJson(schema.toJson()).inPath("$.paths['/test'].get.parameters[0].schema").isObject
                .containsEntry("type", "string")
                .doesNotContainKey("example")
        }

        @Test
        fun `should build request body with content`() {
            val schema = builder()
            schema.path("/users").operation("post") {
                requestBody {
                    description("User to create")
                    required(true)
                    content { mediaType("application/json") { schema { ref("#/components/schemas/User") } } }
                }
            }

            val json = schema.toJson()

            assertThatJson(json).inPath("$.paths['/users'].post.requestBody").isObject
                .containsEntry("description", "User to create")
                .containsEntry("required", true)
            assertThatJson(json).inPath("$.paths['/users'].post.requestBody.content['application/json'].schema").isObject
                .containsEntry($$"$ref", "#/components/schemas/User")
        }

        @Test
        fun `should omit empty request body`() {
            val schema = builder()
            schema.path("/test").operation("get") { requestBody {} }

            assertThatJson(schema.toJson()).inPath("$.paths['/test'].get").isObject.doesNotContainKey("requestBody")
        }
    }

    @Nested
    inner class Responses {

        @Test
        fun `should build responses with content and headers`() {
            val schema = builder()
            schema.path("/users").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content { mediaType("application/json") { schema { ref("#/components/schemas/User") } } }
                        headers {
                            header(name = "X-Request-Id", description = "Request ID", allowEmptyValue = true) {
                                type("string")
                            }
                        }
                    }
                    response("404") { description("Not Found") }
                }
            }

            val json = schema.toJson()

            assertThatJson(json).inPath("$.paths['/users'].get.responses['200'].description").isEqualTo("OK")
            assertThatJson(json).inPath("$.paths['/users'].get.responses['200'].content['application/json'].schema").isObject
                .containsEntry($$"$ref", "#/components/schemas/User")
            assertThatJson(json).inPath("$.paths['/users'].get.responses['200'].headers['X-Request-Id']").isObject
                .containsEntry("description", "Request ID")
                .doesNotContainKey("allowEmptyValue")
            assertThatJson(json).inPath("$.paths['/users'].get.responses['404'].description").isEqualTo("Not Found")
        }

        @Test
        fun `should build content with example`() {
            val schema = builder()
            schema.path("/test").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content { mediaType("text/plain") { schema { type("string") }; example("hello world") } }
                    }
                }
            }

            assertThatJson(schema.toJson()).inPath("$.paths['/test'].get.responses['200'].content['text/plain']").isObject
                .containsEntry("example", "hello world")
        }
    }

    @Nested
    inner class MediaTypes {

        @Test
        fun `should build via lambda with resolved schema`() {
            val schema = builder()
            schema.path("/users").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content { mediaType("application/json") { schema { ref("#/components/schemas/User") } } }
                    }
                }
            }

            assertThatJson(schema.toJson()).inPath("$.paths['/users'].get.responses['200'].content['application/json'].schema").isObject
                .containsEntry($$"$ref", "#/components/schemas/User")
        }

        @Test
        fun `should build via lambda with simple schema`() {
            val schema = builder()
            schema.path("/test").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content { mediaType("text/plain") { schema { type("string") } } }
                    }
                }
            }

            assertThatJson(schema.toJson()).inPath("$.paths['/test'].get.responses['200'].content['text/plain'].schema").isObject
                .containsEntry("type", "string")
        }

        @Test
        fun `should build via lambda with type and format`() {
            val schema = builder()
            schema.path("/test").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content { mediaType("application/json") { schema { type("integer"); format("int32") } } }
                    }
                }
            }

            assertThatJson(schema.toJson()).inPath("$.paths['/test'].get.responses['200'].content['application/json'].schema").isObject
                .containsEntry("type", "integer")
                .containsEntry("format", "int32")
        }

        @Test
        fun `should build via lambda with ref`() {
            val schema = builder()
            schema.path("/test").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content { mediaType("application/json") { schema { ref("#/components/schemas/User") } } }
                    }
                }
            }

            assertThatJson(schema.toJson()).inPath("$.paths['/test'].get.responses['200'].content['application/json'].schema").isObject
                .containsEntry($$"$ref", "#/components/schemas/User")
                .doesNotContainKey("type")
        }

        @Test
        fun `should build via lambda with example`() {
            val schema = builder()
            schema.path("/test").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content {
                            mediaType("text/plain") {
                                schema { type("string") }
                                example("hello world")
                            }
                        }
                    }
                }
            }

            val json = schema.toJson()

            assertThatJson(json).inPath("$.paths['/test'].get.responses['200'].content['text/plain']").isObject
                .containsEntry("example", "hello world")
            assertThatJson(json).inPath("$.paths['/test'].get.responses['200'].content['text/plain'].schema").isObject
                .containsEntry("type", "string")
        }

        @Test
        fun `should build via lambda with json example`() {
            val exampleJson = createArrayNode().apply { add("item1"); add("item2") }
            val schema = builder()
            schema.path("/test").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content {
                            mediaType("application/json") {
                                schema { type("array") }
                                exampleJson(exampleJson)
                            }
                        }
                    }
                }
            }

            assertThatJson(schema.toJson()).inPath("$.paths['/test'].get.responses['200'].content['application/json'].example")
                .isArray.containsExactly("item1", "item2")
        }

        @Test
        fun `should omit schema when no schema set`() {
            val schema = builder()
            schema.path("/test").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content { mediaType("application/json") { example("test") } }
                    }
                }
            }

            assertThatJson(schema.toJson()).inPath("$.paths['/test'].get.responses['200'].content['application/json']").isObject
                .doesNotContainKey("schema")
                .containsEntry("example", "test")
        }

        @Test
        fun `should omit empty simple schema`() {
            val schema = builder()
            schema.path("/test").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content { mediaType("application/json") { schema { } } }
                    }
                }
            }

            assertThatJson(schema.toJson()).inPath("$.paths['/test'].get.responses['200'].content['application/json']").isObject
                .doesNotContainKey("schema")
        }
    }

    @Nested
    inner class ObjectSchemas {

        @Test
        fun `should build with properties`() {
            val schema = builder()
            schema.path("/test").operation("post") {
                requestBody {
                    content {
                        mediaType("application/json") {
                            objectSchema {
                                property("name", "string", null)
                                property("age", "integer", "int32")
                            }
                        }
                    }
                    required(true)
                }
            }

            val json = schema.toJson()
            val basePath = "$.paths['/test'].post.requestBody.content['application/json'].schema"

            assertThatJson(json).inPath(basePath).isObject.containsEntry("type", "object")
            assertThatJson(json).inPath("$basePath.properties.name").isObject.containsEntry("type", "string")
            assertThatJson(json).inPath("$basePath.properties.age").isObject
                .containsEntry("type", "integer")
                .containsEntry("format", "int32")
        }

        @Test
        fun `should build with resolved property`() {
            val schema = builder()
            schema.path("/test").operation("post") {
                requestBody {
                    content {
                        mediaType("application/json") {
                            objectSchema {
                                property("name", "string", null)
                                property("address") { ref("#/components/schemas/Address") }
                            }
                        }
                    }
                    required(true)
                }
            }

            assertThatJson(schema.toJson())
                .inPath("$.paths['/test'].post.requestBody.content['application/json'].schema.properties.address").isObject
                .containsEntry($$"$ref", "#/components/schemas/Address")
        }

        @Test
        fun `should build with array properties`() {
            val schema = builder()
            schema.path("/test").operation("post") {
                requestBody {
                    content {
                        mediaType("application/json") {
                            objectSchema {
                                arrayProperty("tags") { ref("#/components/schemas/Tag") }
                                arrayProperty("scores", "integer", "int32")
                            }
                        }
                    }
                    required(true)
                }
            }

            val json = schema.toJson()
            val basePath = "$.paths['/test'].post.requestBody.content['application/json'].schema.properties"

            assertThatJson(json).inPath("$basePath.tags").isObject.containsEntry("type", "array")
            assertThatJson(json).inPath("$basePath.tags.items").isObject.containsEntry($$"$ref", "#/components/schemas/Tag")
            assertThatJson(json).inPath("$basePath.scores").isObject.containsEntry("type", "array")
            assertThatJson(json).inPath("$basePath.scores.items").isObject
                .containsEntry("type", "integer")
                .containsEntry("format", "int32")
        }

        @Test
        fun `should build with additional properties`() {
            val schema = builder()
            schema.path("/test").operation("post") {
                requestBody {
                    content {
                        mediaType("application/json") { objectSchema { additionalProperties("string", null) } }
                    }
                    required(true)
                }
            }

            val json = schema.toJson()
            val basePath = "$.paths['/test'].post.requestBody.content['application/json'].schema"

            assertThatJson(json).inPath(basePath).isObject.containsEntry("type", "object")
            assertThatJson(json).inPath("$basePath.additionalProperties").isObject.containsEntry("type", "string")
        }

        @Test
        fun `should build with resolved additional properties`() {
            val schema = builder()
            schema.path("/test").operation("post") {
                requestBody {
                    content {
                        mediaType("application/json") {
                            objectSchema { additionalProperties { ref("#/components/schemas/Value") } }
                        }
                    }
                    required(true)
                }
            }

            assertThatJson(schema.toJson())
                .inPath("$.paths['/test'].post.requestBody.content['application/json'].schema.additionalProperties").isObject
                .containsEntry($$"$ref", "#/components/schemas/Value")
        }

        @Test
        fun `should build with example`() {
            val schema = builder()
            schema.path("/test").operation("post") {
                requestBody {
                    content {
                        mediaType("application/json") {
                            objectSchema {
                                additionalProperties("string", null)
                                example("example value")
                            }
                        }
                    }
                    required(true)
                }
            }

            assertThatJson(schema.toJson())
                .inPath("$.paths['/test'].post.requestBody.content['application/json'].schema").isObject
                .containsEntry("type", "object")
                .containsEntry("example", "example value")
        }

        @Test
        fun `applyExamples preserves nested annotation objects and raw values`() {
            val schema = ObjectSchemaBuilder()
            schema.applyExamples(
                listOf(
                    OpenApiExampleProperty(
                        name = "user",
                        objects = arrayOf(
                            OpenApiExampleProperty(name = "id", raw = "42"),
                            OpenApiExampleProperty(name = "name", value = "Ada"),
                        ),
                    )
                )
            )

            assertThatJson(schema.build()).inPath("$.example.user").isObject
                .containsEntry("id", 42)
                .containsEntry("name", "Ada")
        }

        @Test
        fun `last object example replaces the previous representation`() {
            val schema = ObjectSchemaBuilder()
            val example = createObjectNode().put("name", "Ada")
            schema.example("first")
            schema.exampleJson(example)
            assertThatJson(schema.build()).inPath("$.example").isEqualTo(example)

            schema.example("last")
            assertThatJson(schema.build()).inPath("$.example").isEqualTo("last")
        }
    }

    @Nested
    inner class Callbacks {

        @Test
        fun `should build callbacks`() {
            val schema = builder()
            schema.path("/subscribe").operation("post") {
                callbacks {
                    callback("onData", "{request.body#/url}/callback", "post") {
                        summary("Callback summary")
                        description("Callback description")
                        requestBody {
                            content { mediaType("text/plain") { schema { type("string") } } }
                            required(false)
                        }
                        responses { response("200") { description("OK") } }
                    }
                }
            }

            val json = schema.toJson()
            val basePath = "$.paths['/subscribe'].post.callbacks.onData['{request.body#/url}/callback'].post"

            assertThatJson(json).inPath(basePath).isObject
                .containsEntry("summary", "Callback summary")
                .containsEntry("description", "Callback description")
            assertThatJson(json).inPath("$basePath.responses['200'].description").isEqualTo("OK")
        }
    }

    @Nested
    inner class Components {

        @Test
        fun `adding a discriminator does not pull in filtered dependencies`() {
            val schema = builder()
            schema.referenceUser("one.User")
            val string = OpenApiType(simpleName = "String", fullName = "java.lang.String")
            val user = OpenApiType(
                simpleName = "User",
                fullName = "one.User",
                extra = mutableListOf(CustomProperty(name = "kind", type = string)),
            )
            val hidden = OpenApiType(simpleName = "Internal", fullName = "one.Internal")
            schema.addComponentSchema("Owner", ResultScheme(createObjectNode(), setOf(user)))
            schema.resolveComponentReferences { type ->
                assertThat(type).isEqualTo(user)
                val result = createObjectNode()
                result.putObject("properties").putObject("kind").put("type", "string")
                ResultScheme(result, setOf(hidden))
            }
            assertThatJson(schema.toJson()).inPath("$.components.schemas.User.properties.kind.type").isEqualTo("string")
            assertThat(schema.hasComponentSchema("Internal")).isFalse()
        }

        @Test
        fun `generic references without backend definitions still have distinct identities`() {
            val schema = builder()
            val arguments = listOf("Integer", "String")
            val pages = arguments.map { name ->
                val item = OpenApiType(simpleName = name, fullName = "java.lang.$name")
                OpenApiType(simpleName = "Page", fullName = "example.Page", generics = listOf(item))
            }

            schema.addComponentSchema("Owner", ResultScheme(createObjectNode(), pages.toSet()))
            schema.resolveComponentReferences { ResultScheme(createObjectNode(), emptySet()) }
            assertThatJson(schema.toJson()).inPath("$.components.schemas").isObject.containsKeys("Page_Integer", "Page_String")
        }

        @Test
        fun `reusing an existing component does not import filtered runtime dependencies`() {
            val schema = builder()
            schema.referenceUser("one.User")
            val user = OpenApiType(simpleName = "User", fullName = "one.User")
            schema.addComponentSchema("Other", ResultScheme(createObjectNode(), setOf(user)))
            schema.resolveComponentReferences { error("The existing User is already resolved") }
        }

        private fun OpenApiSchemaBuilder.referenceUser(name: String) {
            val user = OpenApiType(simpleName = "User", fullName = name)
            addComponentSchema("Owner", ResultScheme(createObjectNode(), setOf(user)))
            resolveComponentReferences { ResultScheme(createObjectNode().put("type", "object"), emptySet()) }
        }

        @Test
        fun `a second resolution pass cannot rebind a component to another class`() {
            val schema = builder()
            schema.referenceUser("one.User")

            assertThatThrownBy { schema.referenceUser("two.User") }
                .isInstanceOf(IllegalStateException::class.java)
                .hasMessageContaining("one.User")
                .hasMessageContaining("two.User")
        }

        @Test
        fun `documents without type metadata only reuse identical definitions`() {
            val original = builder().apply { referenceUser("one.User") }
            val schema = OpenApiSchemaBuilder.fromJson(original.toJson())
            schema.referenceUser("one.User")

            val different = OpenApiSchemaBuilder.fromJson(
                // language=json
                """{"components":{"schemas":{"User":{"type":"string"}}}}"""
            )
            assertThatThrownBy { different.referenceUser("one.User") }
                .isInstanceOf(IllegalStateException::class.java)
                .hasMessageContaining("@OpenApiName")
        }

        @Test
        fun `should add component schemas`() {
            val userSchema = ResultScheme(createObjectNode().apply {
                put("type", "object")
                set<JsonNode>("properties", createObjectNode().apply {
                    set<JsonNode>("name", createObjectNode().apply { put("type", "string") })
                })
            }, emptySet())

            val schema = builder()
            schema.addComponentSchema("User", userSchema)

            assertThatJson(schema.toJson()).inPath("$.components.schemas.User").isObject.containsEntry("type", "object")
        }

        @Test
        fun `should track component schema existence`() {
            val schema = builder()
            assert(!schema.hasComponentSchema("User"))
            schema.addComponentSchema("User", ResultScheme(createObjectNode(), emptySet()))
            assert(schema.hasComponentSchema("User"))
        }

        @Test
        fun `should resolve component references`() {
            val schema = builder()

            val addressDef = OpenApiType(simpleName = "Address", fullName = "com.example.Address")
            val addressSchema = ResultScheme(createObjectNode().apply {
                put("type", "object")
                set<JsonNode>("properties", createObjectNode().apply {
                    set<JsonNode>("street", createObjectNode().apply { put("type", "string") })
                })
            }, emptySet())

            schema.path("/users").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content {
                            mediaType("application/json") {
                                schema(ResultScheme(
                                    createObjectNode().apply { put($$"$ref", "#/components/schemas/Address") },
                                    setOf(addressDef)
                                ))
                            }
                        }
                    }
                }
            }

            schema.resolveComponentReferences { addressSchema }

            assertThatJson(schema.toJson()).inPath("$.components.schemas.Address").isObject
                .containsEntry("type", "object")
            assertThatJson(schema.toJson()).inPath("$.components.schemas.Address.properties.street").isObject
                .containsEntry("type", "string")
        }

        @Test
        fun `should retain metadata when a matching reference is collected later`() {
            val string = OpenApiType(simpleName = "String", fullName = "java.lang.String")
            val discriminator = CustomProperty(name = "type", type = string)
            val withMetadata = OpenApiType(
                simpleName = "Circle",
                fullName = "com.example.Circle",
                extra = mutableListOf(discriminator),
            )
            val withoutMetadata = OpenApiType(
                simpleName = "Circle",
                fullName = "com.example.Circle",
            )
            val schema = builder()

            schema.addComponentSchema("First", ResultScheme(createObjectNode(), setOf(withMetadata)))
            schema.addComponentSchema("Second", ResultScheme(createObjectNode(), setOf(withoutMetadata)))
            schema.resolveComponentReferences { type ->
                check(type.extra.contains(discriminator))
                ResultScheme(createObjectNode(), emptySet())
            }
        }

        @Test
        fun `should resolve transitive component references`() {
            val schema = builder()

            val userDef = OpenApiType(simpleName = "User", fullName = "com.example.User")
            val addressDef = OpenApiType(simpleName = "Address", fullName = "com.example.Address")

            val userSchema = ResultScheme(createObjectNode().apply {
                put("type", "object")
                set<JsonNode>("properties", createObjectNode().apply {
                    set<JsonNode>("address", createObjectNode().apply { put($$"$ref", "#/components/schemas/Address") })
                })
            }, setOf(addressDef))

            val addressSchema = ResultScheme(createObjectNode().apply {
                put("type", "object")
                set<JsonNode>("properties", createObjectNode().apply {
                    set<JsonNode>("city", createObjectNode().apply { put("type", "string") })
                })
            }, emptySet())

            schema.path("/users").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content {
                            mediaType("application/json") {
                                schema(ResultScheme(
                                    createObjectNode().apply { put($$"$ref", "#/components/schemas/User") },
                                    setOf(userDef)
                                ))
                            }
                        }
                    }
                }
            }

            schema.resolveComponentReferences { type ->
                when (type.fullName) {
                    "com.example.User" -> userSchema
                    "com.example.Address" -> addressSchema
                    else -> ResultScheme(createObjectNode(), emptySet())
                }
            }

            assertThatJson(schema.toJson()).inPath("$.components.schemas.User").isObject.containsEntry("type", "object")
            assertThatJson(schema.toJson()).inPath("$.components.schemas.Address").isObject.containsEntry("type", "object")
        }

        @Test
        fun `should skip java-lang-Object references`() {
            val schema = builder()

            val objectDef = OpenApiType(simpleName = "Object", fullName = "java.lang.Object")

            schema.path("/test").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content {
                            mediaType("application/json") {
                                schema(ResultScheme(
                                    createObjectNode().apply { put($$"$ref", "#/components/schemas/Object") },
                                    setOf(objectDef)
                                ))
                            }
                        }
                    }
                }
            }

            schema.resolveComponentReferences { ResultScheme(createObjectNode(), emptySet()) }

            assertThatJson(schema.toJson()).inPath("$.components.schemas").isObject
                .doesNotContainKey("Object")
        }

        @Test
        fun `should resolve circular references between types`() {
            val schema = builder()

            val aDef = OpenApiType(simpleName = "A", fullName = "com.example.A")
            val bDef = OpenApiType(simpleName = "B", fullName = "com.example.B")

            schema.path("/test").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content {
                            mediaType("application/json") {
                                schema(ResultScheme(
                                    createObjectNode().apply { put($$"$ref", "#/components/schemas/A") },
                                    setOf(aDef)
                                ))
                            }
                        }
                    }
                }
            }

            schema.resolveComponentReferences { type ->
                when (type.fullName) {
                    "com.example.A" -> ResultScheme(createObjectNode().apply { put("type", "object") }, setOf(bDef))
                    "com.example.B" -> ResultScheme(createObjectNode().apply { put("type", "object") }, setOf(aDef))
                    else -> ResultScheme(createObjectNode(), emptySet())
                }
            }

            assertThatJson(schema.toJson()).inPath("$.components.schemas.A").isObject.containsEntry("type", "object")
            assertThatJson(schema.toJson()).inPath("$.components.schemas.B").isObject.containsEntry("type", "object")
        }

        @Test
        fun `should resolve deep transitive chain`() {
            val schema = builder()

            val aDef = OpenApiType(simpleName = "A", fullName = "com.example.A")

            schema.path("/test").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content {
                            mediaType("application/json") {
                                schema(ResultScheme(
                                    createObjectNode().apply { put($$"$ref", "#/components/schemas/A") },
                                    setOf(aDef)
                                ))
                            }
                        }
                    }
                }
            }

            val bDef = OpenApiType(simpleName = "B", fullName = "com.example.B")
            val cDef = OpenApiType(simpleName = "C", fullName = "com.example.C")

            schema.resolveComponentReferences { type ->
                when (type.fullName) {
                    "com.example.A" -> ResultScheme(createObjectNode().apply { put("type", "object") }, setOf(bDef))
                    "com.example.B" -> ResultScheme(createObjectNode().apply { put("type", "object") }, setOf(cDef))
                    "com.example.C" -> ResultScheme(createObjectNode().apply { put("type", "object") }, emptySet())
                    else -> ResultScheme(createObjectNode(), emptySet())
                }
            }

            assertThatJson(schema.toJson()).inPath("$.components.schemas").isObject
                .containsKey("A")
                .containsKey("B")
                .containsKey("C")
        }

        @Test
        fun `should preserve non-schema components in toJson`() {
            val schema = builder().withBasicAuth()
            schema.addComponentSchema("User", ResultScheme(createObjectNode().apply { put("type", "object") }, emptySet()))

            val json = schema.toJson()

            assertThatJson(json).inPath("$.components.securitySchemes.BasicAuth").isObject.containsEntry("type", "http")
            assertThatJson(json).inPath("$.components.schemas.User").isObject.containsEntry("type", "object")
        }
    }

    @Nested
    inner class Serialization {

        @Test
        fun `should round-trip fromJson`() {
            val original = OpenApiSchemaBuilder()
                .openApiVersion("3.1.0")
                .info { it.title("My API").version("1.0") }
            original.path("/users").operation("get") { summary("List users") }

            val roundTripped = OpenApiSchemaBuilder.fromJson(original.toJson()).toJson()

            assertThatJson(roundTripped).isObject.containsEntry("openapi", "3.1.0")
            assertThatJson(roundTripped).inPath("$.info").isObject
                .containsEntry("title", "My API")
                .containsEntry("version", "1.0")
            assertThatJson(roundTripped).inPath("$.paths['/users'].get.summary").isEqualTo("List users")
        }

        @Test
        fun `Javalin route constants reopen the generated path`() {
            val schema = OpenApiSchemaBuilder.fromJson(
                // language=json
                """{"paths":{"/files/{path}":{"get":{"responses":{"200":{"description":"OK"}}}}}}"""
            )
            val route = "/files/<path>"
            assertThat(schema.hasOperation(route, "get")).isTrue()
            schema.path(route).operation("get") {
                security { securityRequirement("BearerAuth") }
            }

            assertThat(schema.pathNames()).containsExactly("/files/{path}")
            val operation = jsonMapper.readTree(schema.toJson()).at("/paths/~1files~1{path}/get")
            assertThat(operation.at("/responses/200/description").asText()).isEqualTo("OK")
            assertThat(operation.at("/security/0").has("BearerAuth")).isTrue()
        }

        @Test
        fun `should identify operations after fromJson`() {
            val original = builder()
            original.path("/users").operation("get") { }

            val schema = OpenApiSchemaBuilder.fromJson(original.toJson())

            assert(schema.hasOperation("/users", "get"))
            assert(!schema.hasOperation("/users", "post"))
        }

        @Test
        fun `should modify schema after fromJson`() {
            val original = """{"openapi":"3.1.0","info":{"title":"API","version":"1.0"},"paths":{},"components":{"schemas":{}}}"""
            val schema = OpenApiSchemaBuilder.fromJson(original)
            schema.path("/new").operation("get") { summary("New endpoint") }

            val json = schema.toJson()

            assertThatJson(json).inPath("$.paths['/new'].get.summary").isEqualTo("New endpoint")
            assertThatJson(json).inPath("$.openapi").isEqualTo("3.1.0")
        }
    }

    @Nested
    inner class MergeBehavior {

        @Test
        fun `only the final response contributes references after replacement and rollback`() {
            val document = builder()
            val path = document.path("/users")
            fun edit(owner: String, fail: Boolean = false) {
                val type = OpenApiType(simpleName = "User", fullName = "$owner.User")
                path.operation("get") {
                    responses {
                        response("200") {
                            content {
                                mediaType("application/json") {
                                    schema(ResultScheme(createObjectNode().put("type", "object"), setOf(type)))
                                }
                            }
                        }
                    }
                    check(!fail)
                }
            }

            edit("first")
            assertThatThrownBy { edit("failed", fail = true) }.isInstanceOf(IllegalStateException::class.java)
            edit("final")
            document.resolveComponentReferences { type ->
                assertThat(type.fullName).isEqualTo("final.User")
                ResultScheme(createObjectNode(), emptySet())
            }
            assertThat(document.hasComponentSchema("User")).isTrue()
        }

        @Nested
        inner class ReusableMessages {

            private val document = OpenApiSchemaBuilder.fromJson(
                // language=json
                $$"""
                {"paths":{"/file":{"post":{
                  "requestBody":{"$ref":"#/components/requestBodies/File"},
                  "responses":{"200":{"$ref":"#/components/responses/Success"}}
                }}}}
                """.trimIndent()
            )
            private val path = document.path("/file")

            @Test
            fun `editing content replaces reusable bodies and responses`() {
                path.operation("post") {
                    requestBody {
                        required(true)
                        content { mediaType("text/plain") { schema { type("string") } } }
                    }
                    responses {
                        response("200") {
                            description("OK")
                            content { mediaType("text/plain") { schema { type("string") } } }
                        }
                    }
                }

                val operation = jsonMapper.readTree(document.toJson()).at("/paths/~1file/post")
                for (node in listOf(operation.path("requestBody"), operation.at("/responses/200"))) {
                    assertThat(node.has($$"$ref")).isFalse()
                    assertThat(node.at("/content/text~1plain/schema/type").asText()).isEqualTo("string")
                }
            }

            @Test
            fun `empty edits leave references intact`() {
                val original = document.toJson()
                path.operation("post") {
                    requestBody {}
                    responses { response("200") {} }
                }
                assertThat(document.toJson()).isEqualTo(original)
            }

            @Test
            fun `required cannot override a request body reference`() {
                val original = document.toJson()
                assertThatThrownBy {
                    path.operation("post") { requestBody { required(true) } }
                }.isInstanceOf(IllegalStateException::class.java)
                assertThat(document.toJson()).isEqualTo(original)
            }

            @Test
            fun `headers cannot override a response reference`() {
                val original = document.toJson()
                assertThatThrownBy {
                    path.operation("post") {
                        responses {
                            response("200") { headers { header("X-Id") { type("string") } } }
                        }
                    }
                }.isInstanceOf(IllegalStateException::class.java)
                assertThat(document.toJson()).isEqualTo(original)
            }
        }

        @Test
        fun `nested edits retain extensions links and examples`() {
            val document = OpenApiSchemaBuilder.fromJson(
                // language=json
                """
                {"paths":{"/file":{"post":{
                  "requestBody":{"x-body":true,"content":{}},
                  "responses":{"200":{"links":{},"x-response":true,"content":{"text/plain":{"examples":{},"x-media":true}}}}
                }}}}
                """.trimIndent()
            )
            document.path("/file").operation("post") {
                requestBody { required(true) }
                responses {
                    response("200") {
                        description("OK")
                        content { mediaType("text/plain") {} }
                    }
                }
            }
            assertThat(document.toJson()).contains("x-body", "x-response", "x-media", "links", "examples")
        }

        @Test
        fun `a single example replaces named examples on an existing media type`() {
            val document = OpenApiSchemaBuilder.fromJson(
                // language=json
                """
                {"paths":{"/file":{"post":{"requestBody":{"content":{
                  "text/plain":{"examples":{"old":{"value":"old"}}},
                  "application/json":{"examples":{"old":{"value":true}}}
                }}}}}}
                """.trimIndent()
            )
            document.path("/file").operation("post") {
                requestBody {
                    content {
                        mediaType("text/plain") { example("new") }
                        mediaType("application/json") { exampleJson(createArrayNode().add(1)) }
                    }
                }
            }

            val content = "$.paths['/file'].post.requestBody.content"
            assertThatJson(document.toJson()).inPath("$content['text/plain']").isObject.containsOnlyKeys("example")
            assertThatJson(document.toJson()).inPath("$content['application/json']").isObject.containsOnlyKeys("example")
        }

        @Test
        fun `failed operation edit leaves the published document unchanged`() {
            val schema = builder()
            schema.path("/users").operation("get") {
                tags("users")
                parameters { parameter("limit", "query") { type("integer") } }
                responses { response("200") { description("Original") } }
            }
            val before = schema.toJson()

            assertThatThrownBy {
                schema.path("/users").operation("get") {
                    addTag("admin")
                    parameters { parameter("name", "query") { type("string") } }
                    responses { response("200") { description("Changed") } }
                    error("Edit failed")
                }
            }.isInstanceOf(IllegalStateException::class.java)

            assertThat(schema.toJson()).isEqualTo(before)
        }

        @Test
        fun `operation field order is independent of configuration order`() {
            val operation = OperationBuilder().apply {
                security { securityRequirement("auth") }
                deprecated(true)
                callbacks { callback("event", "{url}", "post") { summary("Callback") } }
                responses { response("200") { description("OK") } }
                requestBody { description("Body") }
                parameters { parameter("id", "path") { type("string") } }
                summary("Summary")
                tags("users")
            }

            assertThat(operation.build().fieldNames().asSequence().toList()).containsExactly(
                "tags", "summary", "parameters", "requestBody", "responses", "callbacks", "deprecated", "security"
            )
        }

        @Test
        fun `should preserve all fields when reopening operation with empty lambda`() {
            val schema = builder()
            schema.path("/users").operation("get") {
                tags("users")
                summary("List users")
                description("Returns all users")
                operationId("getUsers")
                deprecated(true)
                parameters { parameter("limit", "query") { type("integer") } }
                responses { response("200") { description("OK") } }
                security { securityRequirement("BearerAuth") }
            }

            schema.path("/users").operation("get") {}

            val json = schema.toJson()

            assertThatJson(json).inPath("$.paths['/users'].get.tags").isArray.containsExactly("users")
            assertThatJson(json).inPath("$.paths['/users'].get.summary").isEqualTo("List users")
            assertThatJson(json).inPath("$.paths['/users'].get.description").isEqualTo("Returns all users")
            assertThatJson(json).inPath("$.paths['/users'].get.operationId").isEqualTo("getUsers")
            assertThatJson(json).inPath("$.paths['/users'].get.deprecated").isEqualTo(true)
            assertThatJson(json).inPath("$.paths['/users'].get.parameters").isArray.hasSize(1)
            assertThatJson(json).inPath("$.paths['/users'].get.responses['200'].description").isEqualTo("OK")
            assertThatJson(json).inPath("$.paths['/users'].get.security").isArray.hasSize(1)
        }

        @Test
        fun `should merge only changed field when reopening operation`() {
            val schema = builder()
            schema.path("/users").operation("get") {
                summary("List users")
                operationId("getUsers")
                responses { response("200") { description("OK") } }
            }

            schema.path("/users").operation("get") { summary("Updated summary") }

            val json = schema.toJson()

            assertThatJson(json).inPath("$.paths['/users'].get.summary").isEqualTo("Updated summary")
            assertThatJson(json).inPath("$.paths['/users'].get.operationId").isEqualTo("getUsers")
            assertThatJson(json).inPath("$.paths['/users'].get.responses['200'].description").isEqualTo("OK")
        }

        @Test
        fun `should not affect other methods when reopening one method`() {
            val schema = builder()
            schema.path("/users").operation("get") {
                summary("List users")
                responses { response("200") { description("OK") } }
            }
            schema.path("/users").operation("post") {
                summary("Create user")
                responses { response("201") { description("Created") } }
            }

            schema.path("/users").operation("get") { summary("Updated list users") }

            val json = schema.toJson()

            assertThatJson(json).inPath("$.paths['/users'].get.summary").isEqualTo("Updated list users")
            assertThatJson(json).inPath("$.paths['/users'].get.responses['200'].description").isEqualTo("OK")
            assertThatJson(json).inPath("$.paths['/users'].post.summary").isEqualTo("Create user")
            assertThatJson(json).inPath("$.paths['/users'].post.responses['201'].description").isEqualTo("Created")
        }

        @Test
        fun `should replace tags when explicitly called`() {
            val schema = builder()
            schema.path("/users").operation("get") { tags("users", "admin") }
            schema.path("/users").operation("get") { tags("public") }

            assertThatJson(schema.toJson()).inPath("$.paths['/users'].get.tags").isArray.containsExactly("public")
        }

        @Test
        fun `should append tags with addTag`() {
            val schema = builder()
            schema.path("/users").operation("get") { tags("users") }
            schema.path("/users").operation("get") { addTag("admin") }

            assertThatJson(schema.toJson()).inPath("$.paths['/users'].get.tags").isArray
                .containsExactly("users", "admin")
        }

        @Test
        fun `should append tags with addTags`() {
            val schema = builder()
            schema.path("/users").operation("get") { tags("users") }
            schema.path("/users").operation("get") { addTags(listOf("admin", "public")) }

            assertThatJson(schema.toJson()).inPath("$.paths['/users'].get.tags").isArray
                .containsExactly("users", "admin", "public")
        }

        @Test
        fun `should omit deprecated when not set`() {
            val schema = builder()
            schema.path("/test").operation("get") { summary("Test") }

            assertThatJson(schema.toJson()).inPath("$.paths['/test'].get").isObject
                .doesNotContainKey("deprecated")
        }

        @Test
        fun `should preserve direct mediaType schema on merge`() {
            val schema = builder()
            schema.path("/test").operation("get") {
                responses {
                    response("200") {
                        description("OK")
                        content { mediaType("application/json") { schema { type("string") } } }
                    }
                }
            }

            schema.path("/test").operation("get") {
                responses {
                    response("200") {
                        content { mediaType("application/json") { example("hello") } }
                    }
                }
            }

            val json = schema.toJson()

            assertThatJson(json).inPath("$.paths['/test'].get.responses['200'].content['application/json'].schema.type")
                .isEqualTo("string")
            assertThatJson(json).inPath("$.paths['/test'].get.responses['200'].content['application/json'].example")
                .isEqualTo("hello")
        }

        @Test
        fun `should preserve unknown extension fields`() {
            val jsonWithExtensions = """
            {
                "openapi": "3.1.0",
                "info": { "title": "", "version": "" },
                "paths": {
                    "/test": {
                        "get": {
                            "summary": "Test",
                            "x-custom-field": "custom-value",
                            "externalDocs": { "url": "https://docs.example.com" },
                            "responses": {}
                        }
                    }
                },
                "components": { "schemas": {} }
            }
            """.trimIndent()

            val schema = OpenApiSchemaBuilder.fromJson(jsonWithExtensions)
            schema.path("/test").operation("get") { summary("Updated") }

            val json = schema.toJson()

            assertThatJson(json).inPath("$.paths['/test'].get.summary").isEqualTo("Updated")
            assertThatJson(json).inPath("$.paths['/test'].get.x-custom-field").isEqualTo("custom-value")
            assertThatJson(json).inPath("$.paths['/test'].get.externalDocs.url").isEqualTo("https://docs.example.com")
        }

        @Nested
        inner class Parameters {

            @Test
            fun `should append parameters with different names`() {
                val schema = builder()
                schema.path("/users").operation("get") {
                    parameters { parameter("limit", "query") { type("integer") } }
                }
                schema.path("/users").operation("get") {
                    parameters { parameter("name", "query") { type("string") } }
                }

                val json = schema.toJson()

                assertThatJson(json).inPath("$.paths['/users'].get.parameters").isArray.hasSize(2)
                assertThatJson(json).inPath("$.paths['/users'].get.parameters[0].name").isEqualTo("limit")
                assertThatJson(json).inPath("$.paths['/users'].get.parameters[1].name").isEqualTo("name")
            }

            @Test
            fun `should replace parameter with same name and location`() {
                val schema = builder()
                schema.path("/users").operation("get") {
                    parameters {
                        parameter("limit", "query", description = "Old desc") { type("integer") }
                    }
                }
                schema.path("/users").operation("get") {
                    parameters {
                        parameter("limit", "query", description = "New desc") { type("integer") }
                    }
                }

                val json = schema.toJson()

                assertThatJson(json).inPath("$.paths['/users'].get.parameters").isArray.hasSize(1)
                assertThatJson(json).inPath("$.paths['/users'].get.parameters[0].description").isEqualTo("New desc")
            }

            @Test
            fun `should allow same parameter name in different locations`() {
                val schema = builder()
                schema.path("/users").operation("get") {
                    parameters {
                        parameter("id", "query") { type("string") }
                        parameter("id", "header") { type("string") }
                    }
                }

                val json = schema.toJson()

                assertThatJson(json).inPath("$.paths['/users'].get.parameters").isArray.hasSize(2)
                assertThatJson(json).inPath("$.paths['/users'].get.parameters[0].in").isEqualTo("query")
                assertThatJson(json).inPath("$.paths['/users'].get.parameters[1].in").isEqualTo("header")
            }

            @Test
            fun `should use content wrapper for parameter with complex type references`() {
                val sorterDef = OpenApiType(simpleName = "Sorter", fullName = "com.example.Sorter")
                val schema = builder()
                schema.path("/users").operation("get") {
                    parameters {
                        parameter(
                            name = "sorter",
                            location = "query",
                            schema = ResultScheme(
                                createObjectNode().apply {
                                    put("type", "array")
                                    set<JsonNode>("items", createObjectNode().put("\$ref", "#/components/schemas/Sorter"))
                                },
                                setOf(sorterDef)
                            ),
                            description = "JSON encoded sort criteria",
                        )
                    }
                }

                val json = schema.toJson()
                val paramPath = "$.paths['/users'].get.parameters[0]"

                assertThatJson(json).inPath("$paramPath.name").isEqualTo("sorter")
                assertThatJson(json).inPath("$paramPath.in").isEqualTo("query")
                assertThatJson(json).inPath("$paramPath.description").isEqualTo("JSON encoded sort criteria")
                assertThatJson(json).inPath(paramPath).isObject.doesNotContainKey("schema")
                assertThatJson(json).inPath("$paramPath.content.application/json.schema.type").isEqualTo("array")
                assertThatJson(json).inPath("$paramPath.content.application/json.schema.items.\$ref").isEqualTo("#/components/schemas/Sorter")
            }

            @Test
            fun `should use schema directly for parameter without references`() {
                val schema = builder()
                schema.path("/users").operation("get") {
                    parameters {
                        parameter(
                            name = "limit",
                            location = "query",
                            schema = ResultScheme(
                                createObjectNode().apply { put("type", "integer") },
                                emptySet()
                            ),
                        )
                    }
                }

                val json = schema.toJson()
                val paramPath = "$.paths['/users'].get.parameters[0]"

                assertThatJson(json).inPath(paramPath).isObject.doesNotContainKey("content")
                assertThatJson(json).inPath("$paramPath.schema.type").isEqualTo("integer")
            }
        }

        @Nested
        inner class RequestBody {

            @Test
            fun `should preserve request body when reopened with empty lambda`() {
                val schema = builder()
                schema.path("/users").operation("post") {
                    requestBody {
                        description("User to create")
                        required(true)
                        content { mediaType("application/json") { schema { ref("#/components/schemas/User") } } }
                    }
                }

                schema.path("/users").operation("post") { requestBody {} }

                val json = schema.toJson()

                assertThatJson(json).inPath("$.paths['/users'].post.requestBody.description").isEqualTo("User to create")
                assertThatJson(json).inPath("$.paths['/users'].post.requestBody.required").isEqualTo(true)
                assertThatJson(json).inPath("$.paths['/users'].post.requestBody.content['application/json'].schema.\$ref")
                    .isEqualTo("#/components/schemas/User")
            }

            @Test
            fun `should add content type to existing request body`() {
                val schema = builder()
                schema.path("/users").operation("post") {
                    requestBody {
                        description("User payload")
                        required(true)
                        content { mediaType("application/json") { schema { ref("#/components/schemas/User") } } }
                    }
                }

                schema.path("/users").operation("post") {
                    requestBody {
                        content { mediaType("application/xml") { schema { type("object") } } }
                    }
                }

                val json = schema.toJson()

                assertThatJson(json).inPath("$.paths['/users'].post.requestBody.description").isEqualTo("User payload")
                assertThatJson(json).inPath("$.paths['/users'].post.requestBody.required").isEqualTo(true)
                assertThatJson(json).inPath("$.paths['/users'].post.requestBody.content['application/json'].schema.\$ref")
                    .isEqualTo("#/components/schemas/User")
                assertThatJson(json).inPath("$.paths['/users'].post.requestBody.content['application/xml'].schema.type")
                    .isEqualTo("object")
            }
        }

        @Nested
        inner class ResponsesMerge {

            @Test
            fun `should add new response status while preserving existing ones`() {
                val schema = builder()
                schema.path("/users").operation("get") {
                    responses { response("200") { description("OK") } }
                }
                schema.path("/users").operation("get") {
                    responses { response("404") { description("Not Found") } }
                }

                val json = schema.toJson()

                assertThatJson(json).inPath("$.paths['/users'].get.responses['200'].description").isEqualTo("OK")
                assertThatJson(json).inPath("$.paths['/users'].get.responses['404'].description").isEqualTo("Not Found")
            }

            @Test
            fun `should merge response content when reopening same status code`() {
                val schema = builder()
                schema.path("/users").operation("get") {
                    responses {
                        response("200") {
                            description("OK")
                            content { mediaType("application/json") { schema { ref("#/components/schemas/User") } } }
                        }
                    }
                }

                schema.path("/users").operation("get") {
                    responses {
                        response("200") {
                            content { mediaType("application/xml") { schema { type("object") } } }
                        }
                    }
                }

                val json = schema.toJson()

                assertThatJson(json).inPath("$.paths['/users'].get.responses['200'].description").isEqualTo("OK")
                assertThatJson(json).inPath("$.paths['/users'].get.responses['200'].content['application/json'].schema.\$ref")
                    .isEqualTo("#/components/schemas/User")
                assertThatJson(json).inPath("$.paths['/users'].get.responses['200'].content['application/xml'].schema.type")
                    .isEqualTo("object")
            }

            @Test
            fun `should preserve media type schema when adding example`() {
                val schema = builder()
                schema.path("/test").operation("get") {
                    responses {
                        response("200") {
                            description("OK")
                            content { mediaType("application/json") { schema { type("string") } } }
                        }
                    }
                }

                schema.path("/test").operation("get") {
                    responses {
                        response("200") {
                            content { mediaType("application/json") { example("hello") } }
                        }
                    }
                }

                val json = schema.toJson()

                assertThatJson(json).inPath("$.paths['/test'].get.responses['200'].content['application/json'].schema.type")
                    .isEqualTo("string")
                assertThatJson(json).inPath("$.paths['/test'].get.responses['200'].content['application/json'].example")
                    .isEqualTo("hello")
            }

            @Test
            fun `should merge headers when reopening response`() {
                val schema = builder()
                schema.path("/test").operation("get") {
                    responses {
                        response("200") {
                            description("OK")
                            headers { header("X-Request-Id") { type("string") } }
                        }
                    }
                }

                schema.path("/test").operation("get") {
                    responses {
                        response("200") {
                            headers { header("X-Rate-Limit") { type("integer") } }
                        }
                    }
                }

                val json = schema.toJson()

                assertThatJson(json).inPath("$.paths['/test'].get.responses['200'].headers['X-Request-Id'].schema.type")
                    .isEqualTo("string")
                assertThatJson(json).inPath("$.paths['/test'].get.responses['200'].headers['X-Rate-Limit'].schema.type")
                    .isEqualTo("integer")
            }
        }

        @Nested
        inner class SecurityMerge {

            @Test
            fun `an empty security block keeps inherited security`() {
                val schema = builder().withGlobalSecurity("BearerAuth")
                schema.path("/private").operation("get") { security {} }

                assertThatJson(schema.toJson()).inPath("$.paths['/private'].get").isObject.doesNotContainKey("security")
            }

            @Test
            fun `editing a summary preserves an explicit opt out from global security`() {
                val schema = OpenApiSchemaBuilder.fromJson(
                    // language=json
                    """
                    {
                      "security": [{"auth": []}],
                      "paths": {
                        "/public": {"get": {"security": []}},
                        "/private": {"get": {}}
                      }
                    }
                    """
                )
                schema.path("/public").operation("get") { summary("Public") }
                schema.path("/private").operation("get") { summary("Private") }

                val document = schema.toJson()
                assertThatJson(document).inPath("$.paths['/public'].get.security").isArray.isEmpty()
                assertThatJson(document).inPath("$.paths['/private'].get").isObject.doesNotContainKey("security")
            }

            @Test
            fun `should append security requirements when reopening operation`() {
                val schema = builder()
                schema.path("/secure").operation("get") {
                    security { securityRequirement("BearerAuth") }
                }
                schema.path("/secure").operation("get") {
                    security { securityRequirement("OAuth2", "read") }
                }

                val json = schema.toJson()

                assertThatJson(json).inPath("$.paths['/secure'].get.security").isArray.hasSize(2)
                assertThatJson(json).inPath("$.paths['/secure'].get.security[0].BearerAuth").isArray.isEmpty()
                assertThatJson(json).inPath("$.paths['/secure'].get.security[1].OAuth2").isArray.containsExactly("read")
            }
        }

        @Nested
        inner class CallbacksMerge {

            @Test
            fun `should merge callbacks when reopening operation`() {
                val schema = builder()
                schema.path("/subscribe").operation("post") {
                    callbacks {
                        callback("onData", "{url}/data", "post") {
                            summary("Data callback")
                            responses { response("200") { description("OK") } }
                        }
                    }
                }

                schema.path("/subscribe").operation("post") {
                    callbacks {
                        callback("onError", "{url}/error", "post") { summary("Error callback") }
                    }
                }

                val json = schema.toJson()

                assertThatJson(json).inPath("$.paths['/subscribe'].post.callbacks.onData['{url}/data'].post.summary")
                    .isEqualTo("Data callback")
                assertThatJson(json).inPath("$.paths['/subscribe'].post.callbacks.onError['{url}/error'].post.summary")
                    .isEqualTo("Error callback")
            }

            @Test
            fun `should merge callback operation fields when reopening same callback`() {
                val schema = builder()
                schema.path("/subscribe").operation("post") {
                    callbacks {
                        callback("onData", "{url}/cb", "post") {
                            summary("Original summary")
                            description("Original description")
                        }
                    }
                }

                schema.path("/subscribe").operation("post") {
                    callbacks {
                        callback("onData", "{url}/cb", "post") { summary("Updated summary") }
                    }
                }

                val json = schema.toJson()

                assertThatJson(json).inPath("$.paths['/subscribe'].post.callbacks.onData['{url}/cb'].post.summary")
                    .isEqualTo("Updated summary")
                assertThatJson(json).inPath("$.paths['/subscribe'].post.callbacks.onData['{url}/cb'].post.description")
                    .isEqualTo("Original description")
            }
        }

        @Test
        fun `should extend compile-time generated schema at runtime via fromJson`() {
            val compileTimeJson = """
            {
                "openapi": "3.1.0",
                "info": { "title": "Generated API", "version": "1.0" },
                "paths": {
                    "/users": {
                        "get": {
                            "tags": ["users"],
                            "summary": "Get users",
                            "operationId": "getUsers",
                            "parameters": [
                                { "name": "page", "in": "query", "schema": { "type": "integer" } }
                            ],
                            "responses": {
                                "200": {
                                    "description": "OK",
                                    "content": {
                                        "application/json": {
                                            "schema": { "${'$'}ref": "#/components/schemas/User" }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                "components": { "schemas": { "User": { "type": "object" } } }
            }
            """.trimIndent()

            val schema = OpenApiSchemaBuilder.fromJson(compileTimeJson)
            schema.server { it.url("https://api.example.com") }.withBearerAuth()
            schema.path("/users").operation("get") {
                security { securityRequirement("BearerAuth") }
            }

            val json = schema.toJson()

            assertThatJson(json).inPath("$.paths['/users'].get.tags").isArray.containsExactly("users")
            assertThatJson(json).inPath("$.paths['/users'].get.summary").isEqualTo("Get users")
            assertThatJson(json).inPath("$.paths['/users'].get.operationId").isEqualTo("getUsers")
            assertThatJson(json).inPath("$.paths['/users'].get.parameters[0].name").isEqualTo("page")
            assertThatJson(json).inPath("$.paths['/users'].get.responses['200'].description").isEqualTo("OK")
            assertThatJson(json).inPath("$.paths['/users'].get.responses['200'].content['application/json'].schema.\$ref")
                .isEqualTo("#/components/schemas/User")

            assertThatJson(json).inPath("$.servers[0].url").isEqualTo("https://api.example.com")
            assertThatJson(json).inPath("$.components.securitySchemes.BearerAuth.scheme").isEqualTo("bearer")
            assertThatJson(json).inPath("$.paths['/users'].get.security[0].BearerAuth").isArray.isEmpty()
        }
    }
}
