package io.javalin.openapi.dynamic.hook

import com.fasterxml.jackson.databind.JsonNode
import io.javalin.Javalin
import io.javalin.config.JavalinConfig
import io.javalin.http.HandlerType
import io.javalin.openapi.experimental.processor.shared.jsonMapper
import io.javalin.openapi.plugin.OpenApiPlugin
import io.javalin.openapi.plugin.redoc.ReDocPlugin
import io.javalin.openapi.plugin.swagger.SwaggerPlugin
import io.javalin.router.Endpoint
import kong.unirest.Unirest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.URLClassLoader

internal fun openApiDocument(version: String? = null, configure: (JavalinConfig) -> Unit): JsonNode {
    val app = Javalin.start { config ->
        config.jetty.port = 0
        configure(config)
    }

    try {
        val query = version?.let { "?v=$it" }.orEmpty()
        val response = Unirest.get("http://localhost:${app.port()}/openapi$query").asString()
        assertThat(response.status).isEqualTo(200)
        return jsonMapper.readTree(response.body)
    } finally {
        app.stop()
    }
}

class DynamicOpenApiHookTest {

    @Test
    fun `an empty index from JSON Schema processing still serves the default document`(@TempDir resources: File) {
        val index = resources.resolve("openapi-plugin/.index")
        index.parentFile.mkdirs()
        index.createNewFile()

        URLClassLoader(arrayOf(resources.toURI().toURL()), null).use { loader ->
            val document = openApiDocument { config ->
                config.registerPlugin(OpenApiPlugin { it.withResourceClassLoader(loader).withHook(RegisteredRoutesHook()) })
                config.routes.get("/users") { }
            }

            assertThat(document.at("/paths/~1users/get/responses").has("200")).isTrue()
        }
    }

    @Test
    fun `autogenerates docs for registered user routes`() {
        val document = openApiDocument { config ->
            config.registerPlugin(OpenApiPlugin { it.withHook(RegisteredRoutesHook()) })
            config.routes.get("/users") { }
            config.routes.post("/users") { }
            config.routes.get("/users/{id}") { }
        }

        val paths = document.path("paths")

        assertThat(document.path("info").has("title")).isTrue()
        assertThat(document.path("info").has("version")).isTrue()
        assertThat(paths.has("/openapi")).isFalse()
        assertThat(paths.path("/users").has("get")).isTrue()
        assertThat(paths.path("/users").has("post")).isTrue()

        val byId = paths.path("/users/{id}").path("get")
        assertThat(byId.path("responses").path("200").path("description").asText()).isEqualTo("OK")

        val idParam = byId.path("parameters")[0]
        assertThat(idParam.path("name").asText()).isEqualTo("id")
        assertThat(idParam.path("in").asText()).isEqualTo("path")
        assertThat(idParam.path("required").asBoolean()).isTrue()
        assertThat(idParam.path("schema").path("type").asText()).isEqualTo("string")
    }

    @Test
    fun `overriding the schema of a discovered path parameter keeps it required`() {
        val document = openApiDocument { config ->
            config.registerPlugin(OpenApiPlugin { it.withHook(RegisteredRoutesHook()) })
            config.routes.addEndpoint(
                Endpoint.create(HandlerType.GET, "/users/{id}")
                    .addMetadata(OpenApiMetadata {
                        parameters {
                            parameter(name = "id", location = "path") { type("integer") }
                        }
                    })
                    .handler { }
            )
        }

        val parameters = document.path("paths").path("/users/{id}").path("get").path("parameters")
        val id = parameters.single()
        assertThat(id.at("/schema/type").asText()).isEqualTo("integer")
        assertThat(id.path("required").asBoolean()).isTrue()
    }

    @Test
    fun `ignores routes registered by OpenAPI plugins by default`() {
        val document = openApiDocument { config ->
            config.registerPlugin(OpenApiPlugin { it.withHook(RegisteredRoutesHook()) })
            config.registerPlugin(SwaggerPlugin { swagger ->
                swagger
                    .withUiPath("/documentation/swagger")
                    .withWebJarPath("/documentation/assets/swagger")
            })
            config.registerPlugin(ReDocPlugin { redoc ->
                redoc
                    .withUiPath("/documentation/redoc")
                    .withWebJarPath("/documentation/assets/redoc")
            })
            config.routes.get("/users") { }
        }

        val paths = document.path("paths").fieldNames().asSequence().toList()

        assertThat(paths).containsExactly("/users")
    }

    @Test
    fun `Swagger links select the generated version including build metadata`(@TempDir resources: File) {
        val folder = resources.resolve("openapi-plugin").apply { mkdirs() }
        val version = "1.2.0+build.7"
        folder.resolve(".index").writeText("openapi-$version.json")
        folder.resolve("openapi-$version.json").writeText(
            // language=json
            """{"paths":{"/release":{"get":{}}}}"""
        )
        URLClassLoader(arrayOf(resources.toURI().toURL()), null).use { loader ->
            val app = Javalin.start { config ->
                config.jetty.port = 0
                config.router.contextPath = "/api"
                config.registerPlugin(OpenApiPlugin { it.withResourceClassLoader(loader) })
                config.registerPlugin(SwaggerPlugin { it.withResourceClassLoader(loader) })
            }
            try {
                val url = "http://localhost:${app.port()}"
                val page = Unirest.get("$url/api/swagger").asString().body
                val link = page.substringAfter("name: '$version', url: '").substringBefore("'")
                assertThat(link).startsWith("/api/openapi?v=")
                val response = Unirest.get(url + link).asString()
                assertThat(response.status).isEqualTo(200)
                assertThat(jsonMapper.readTree(response.body).path("paths").has("/release")).isTrue()
            } finally {
                app.stop()
            }
        }
    }

    @Test
    fun `custom asset mounts serve the scripts linked by both documentation pages`() {
        val app = Javalin.start { config ->
            config.jetty.port = 0
            config.router.contextPath = "/api"
            config.registerPlugin(SwaggerPlugin { it.withWebJarPath("/assets/swagger/") })
            config.registerPlugin(ReDocPlugin { it.withWebJarPath("/assets/redoc") })
        }

        try {
            val url = "http://localhost:${app.port()}"
            for (page in listOf("swagger", "redoc")) {
                val html = Unirest.get("$url/api/$page").asString().body
                val scripts = Regex("<script src=\"([^\"]+)\"").findAll(html).map { it.groupValues[1] }.toList()
                assertThat(scripts).isNotEmpty()
                for (script in scripts) {
                    assertThat(script).startsWith("/api/assets/$page/")
                    assertThat(Unirest.get(url + script).asString().status).isEqualTo(200)
                }
            }
        } finally {
            app.stop()
        }
    }

    @Test
    fun `includes default ignored routes when configured`() {
        val document = openApiDocument { config ->
            config.registerPlugin(
                OpenApiPlugin {
                    it.withHook(RegisteredRoutesHook { routes -> routes.clearDefaultIgnoredRoutes() })
                }
            )
            config.routes.get("/users") { }
        }

        val paths = document.path("paths")

        assertThat(paths.has("/openapi")).isTrue()
        assertThat(paths.has("/users")).isTrue()
    }

    @Test
    fun `ignores configured path prefixes without matching adjacent paths`() {
        val document = openApiDocument { config ->
            config.registerPlugin(
                OpenApiPlugin {
                    it.withHook(RegisteredRoutesHook { routes -> routes.withIgnoredPathPrefix("/assets/*") })
                }
            )
            config.routes.get("/assets/logo.svg") { }
            config.routes.get("/assets-admin") { }
        }

        val paths = document.path("paths")

        assertThat(paths.has("/assets/logo.svg")).isFalse()
        assertThat(paths.has("/assets-admin")).isTrue()
    }

    @Test
    fun `summary metadata preserves the generated response`() {
        val document = openApiDocument { config ->
            config.registerPlugin(OpenApiPlugin { it.withHook(RegisteredRoutesHook()) })
            config.routes.addEndpoint(
                Endpoint.create(HandlerType.GET, "/users")
                    .addMetadata(OpenApiMetadata { summary("List users") })
                    .handler { }
            )
        }

        val operation = document.path("paths").path("/users").path("get")
        assertThat(operation.path("summary").asText()).isEqualTo("List users")
        assertThat(operation.path("responses").path("200").path("description").asText()).isEqualTo("OK")
    }

    @Test
    fun `metadata preserves responses from existing documentation`() {
        val document = openApiDocument { config ->
            config.registerPlugin(OpenApiPlugin { plugin ->
                plugin.withHook { context ->
                    context.builder.path("/users").operation("post") {
                        responses { response("201") { description("Created") } }
                    }
                }
                plugin.withHook(RegisteredRoutesHook())
            })
            config.routes.addEndpoint(
                Endpoint.create(HandlerType.POST, "/users")
                    .addMetadata(OpenApiMetadata { summary("Create a user") })
                    .handler { }
            )
        }

        val operation = document.path("paths").path("/users").path("post")
        assertThat(operation.path("summary").asText()).isEqualTo("Create a user")
        assertThat(operation.path("responses").fieldNames().asSequence().toList()).containsExactly("201")
        assertThat(operation.path("responses").path("201").path("description").asText()).isEqualTo("Created")
    }

    @Test
    fun `enriches a route from OpenApiMetadata`() {
        val document = openApiDocument { config ->
            config.registerPlugin(OpenApiPlugin { it.withHook(RegisteredRoutesHook()) })
            config.routes.addEndpoint(
                Endpoint.create(HandlerType.GET, "/users/{id}")
                    .addMetadata(OpenApiMetadata {
                        summary("Get a user")
                        responses {
                            response("200") {
                                description("The user")
                                content { mediaType("application/json") { schema(User::class.java) } }
                            }
                        }
                    })
                    .handler { }
            )
        }

        val get = document.path("paths").path("/users/{id}").path("get")

        assertThat(get.path("summary").asText()).isEqualTo("Get a user")
        assertThat(get.path("responses").path("200").path("description").asText()).isEqualTo("The user")
        assertThat(get.path("parameters")[0].path("name").asText()).isEqualTo("id")

        val schema = get.path("responses").path("200").path("content").path("application/json").path("schema")
        assertThat(schema.path($$"$ref").asText()).isEqualTo("#/components/schemas/User")

        val user = document.path("components").path("schemas").path("User")
        assertThat(user.path("type").asText()).isEqualTo("object")
        assertThat(user.path("properties").fieldNames().asSequence().toList()).containsExactlyInAnyOrder("id", "name")
    }

    @Test
    fun `leaves an existing operation untouched when no runtime metadata is present`() {
        val document = openApiDocument { config ->
            config.registerPlugin(
                OpenApiPlugin { plugin ->
                    plugin.withHook { context ->
                        context.builder.path("/users/{id}").operation("get") {
                            summary("Find a user")
                            parameters {
                                parameter("id", "path", required = true) { type("integer") }
                            }
                            responses {
                                response("200") { description("A user") }
                            }
                        }
                    }
                    plugin.withHook(RegisteredRoutesHook())
                }
            )
            config.routes.get("/users/{id}") { }
        }

        val operation = document.path("paths").path("/users/{id}").path("get")

        assertThat(operation.path("summary").asText()).isEqualTo("Find a user")
        assertThat(operation.path("parameters")[0].path("schema").path("type").asText()).isEqualTo("integer")
        assertThat(operation.path("responses").path("200").path("description").asText()).isEqualTo("A user")
    }
}
