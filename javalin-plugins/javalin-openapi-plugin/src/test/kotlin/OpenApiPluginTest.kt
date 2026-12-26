import io.javalin.Javalin
import io.javalin.openapi.OpenApi
import io.javalin.openapi.dynamic.ReflectionSchemaContext
import io.javalin.openapi.experimental.processor.shared.jsonMapper
import io.javalin.openapi.plugin.OpenApiPlugin
import io.javalin.openapi.plugin.OpenApiPluginConfiguration
import kong.unirest.Unirest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class OpenApiPluginTest {

    @OpenApi(
        path = "/test",
    )
    private object OpenApiTest

    private data class DefinitionConfigurationUser(val id: String)

    private fun openApiDocument(configure: (OpenApiPluginConfiguration) -> Unit): String {
        val app = Javalin.start { config ->
            config.jetty.port = 0
            config.registerPlugin(OpenApiPlugin(configure))
        }

        try {
            val response = Unirest.get("http://localhost:${app.port()}/openapi").asString()
            assertThat(response.status).isEqualTo(200)
            return response.body
        } finally {
            app.stop()
        }
    }

    @Test
    fun `failed renders retry and successful renders stay cached`() {
        var attempts = 0
        val app = Javalin.start { config ->
            config.jetty.port = 0
            config.registerPlugin(OpenApiPlugin {
                it.withDefinitionProcessor { json ->
                    check(++attempts > 1)
                    json.toString()
                }
            })
        }
        try {
            val statuses = List(3) { Unirest.get("http://localhost:${app.port()}/openapi").asString().status }
            assertThat(statuses).containsExactly(500, 200, 200)
            assertThat(attempts).isEqualTo(2)
        } finally {
            app.stop()
        }
    }

    @Test
    fun `should support schema modifications in definition configuration`() {
        val response = openApiDocument { plugin ->
            plugin.withDefinitionConfiguration { _, builder ->
                builder.info { it.title("My API") }
            }
        }

        assertThat(response).contains(""""title" : "My API"""")
    }

    @Test
    fun `should support empty definition configuration`() {
        val response = openApiDocument { plugin ->
            plugin.withDefinitionConfiguration { _, _ -> }
        }

        assertThat(response).contains(""""title" : """"")
    }

    @Test
    fun `should support explicit schema reference resolution in definition configuration`() {
        val schemaContext = ReflectionSchemaContext()
        val response = openApiDocument { plugin ->
            plugin.withDefinitionConfiguration { _, builder ->
                builder.path("/runtime-user").operation("get") {
                    responses {
                        response("200") {
                            description("OK")
                            content {
                                mediaType("application/json") {
                                    schema(schemaContext.inlineSchema(DefinitionConfigurationUser::class.java))
                                }
                            }
                        }
                    }
                }
                builder.resolveComponentReferences(schemaContext::componentSchema)
            }
        }

        val document = jsonMapper.readTree(response)
        val schema = document.at("/paths/~1runtime-user/get/responses/200/content/application~1json/schema")
        val user = document.at("/components/schemas/DefinitionConfigurationUser")
        assertThat(schema.path("\$ref").asText()).isEqualTo("#/components/schemas/DefinitionConfigurationUser")
        assertThat(user.path("properties").has("id")).isTrue()
    }
}
