package io.javalin.openapi.dynamic.hook

import com.fasterxml.jackson.databind.JsonNode
import io.javalin.Javalin
import io.javalin.http.HandlerType
import io.javalin.openapi.OpenApiName
import io.javalin.openapi.experimental.processor.shared.jsonMapper
import io.javalin.openapi.plugin.OpenApiPlugin
import io.javalin.openapi.schema.OpenApiDocuments
import io.javalin.router.Endpoint
import kong.unirest.Unirest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.URLClassLoader

class MixedDocumentsTest {

    @Test
    fun `discovery follows the router and only emits supported operations`() {
        val document = openApiDocument(version = "v2") { config ->
            config.router.caseInsensitiveRoutes = true
            config.router.treatMultipleSlashesAsSingleSlash = true
            config.registerPlugin(OpenApiPlugin {
                it.withHook(RegisteredRoutesHook { routes -> routes.withIgnoredPathPrefix("/assets") })
            })
            config.routes.get("/Internal/") {}
            config.routes.get("//account") {}
            config.routes.get("assets/file") {}
            config.routes.query("/lookup") {}
            config.routes.get("/items/{id}") {}
            config.routes.post("/items/{number}") {}
        }

        val paths = document.path("paths")
        assertThat(paths.fieldNames().asSequence().toList()).containsExactlyInAnyOrder("/files/{path}", "/items/{id}")
        assertThat(paths.path("/items/{id}").at("/post/parameters/0/name").asText()).isEqualTo("id")
    }

    @Test
    fun `runtime metadata follows the method when compiled paths differ by a trailing slash`(@TempDir resources: File) {
        val folder = resources.resolve("openapi-plugin").apply { mkdirs() }
        folder.resolve(".index").writeText("openapi-default.json")
        folder.resolve("openapi-default.json").writeText(
            // language=json
            """{"paths":{"/users":{"get":{}},"/users/":{"post":{}}}}"""
        )

        URLClassLoader(arrayOf(resources.toURI().toURL()), null).use { loader ->
            val document = openApiDocument { config ->
                config.router.ignoreTrailingSlashes = true
                config.registerPlugin(OpenApiPlugin { it.withResourceClassLoader(loader).withHook(RegisteredRoutesHook()) })
                config.routes.addEndpoint(
                    Endpoint.create(HandlerType.GET, "/users")
                        .addMetadata(OpenApiMetadata { summary("List users") })
                        .handler { }
                )
            }

            val paths = document.path("paths")
            assertThat(paths.path("/users").at("/get/summary").asText()).isEqualTo("List users")
            assertThat(paths.path("/users/").has("get")).isFalse()
        }
    }

    @Test
    fun `a loader delegating single resource lookups keeps ignored routes private`() {
        val loader = object : ClassLoader(null) {
            override fun getResource(name: String) =
                CompiledRoutes::class.java.classLoader.getResource(name)
        }
        val document = openApiDocument(version = "v1") { config ->
            config.registerPlugin(OpenApiPlugin { it.withResourceClassLoader(loader).withHook(RegisteredRoutesHook()) })
            config.routes.get("/internal") { }
        }

        assertThat(document.path("paths").has("/account")).isTrue()
        assertThat(document.path("paths").has("/internal")).isFalse()
    }

    @Test
    fun `other current modules contribute exclusions but not component identities`(@TempDir resources: File) {
        val folder = resources.resolve("openapi-plugin").apply { mkdirs() }
        folder.resolve(".index").writeText("openapi-default.json")
        folder.resolve("openapi-default.json").writeText("{}")
        folder.resolve(".metadata").writeText("""{"operations":["get /private"]}""")
        val current = CompiledRoutes::class.java.protectionDomain.codeSource.location
        val other = resources.toURI().toURL()

        for (urls in listOf(arrayOf(current, other), arrayOf(other, current))) {
            URLClassLoader(urls, null).use { loader ->
                val builder = OpenApiDocuments.load(loader).getValue("default")
                assertThat(builder.declaredOperations).contains("get /private", "get /internal")
            }
        }
    }

    @Test
    fun `discovery respects ignored and versioned operations but adds new methods and routes`() {
        val app = Javalin.start { config ->
            config.jetty.port = 0
            config.registerPlugin(OpenApiPlugin { it.withHook(RegisteredRoutesHook()) })
            config.routes.get("/internal") { }
            config.routes.get("/account") { }
            config.routes.post("/account") { }
            config.routes.get("/files/<path>") { }
            config.routes.get("/live") { }
        }

        fun paths(version: String): JsonNode {
            val result = Unirest.get("http://localhost:${app.port()}/openapi?v=$version").asString()
            assertThat(result.status).isEqualTo(200)
            return jsonMapper.readTree(result.body).path("paths")
        }

        try {
            val v1 = paths("v1")
            val v2 = paths("v2")
            assertThat(v1.fieldNames().asSequence().toList()).containsExactlyInAnyOrder("/account", "/live")
            assertThat(v2.fieldNames().asSequence().toList()).containsExactlyInAnyOrder("/account", "/files/{path}", "/live")
            assertThat(v1.path("/account").has("get")).isTrue()
            assertThat(v2.path("/account").has("get")).isFalse()
            assertThat(v1.path("/account").has("post")).isTrue()
            assertThat(v2.path("/account").has("post")).isTrue()
            assertThat(v2.path("/files/{path}").at("/get/responses").fieldNames().asSequence().toList()).containsExactly("204")
        } finally {
            app.stop()
        }
    }

    @Test
    fun `explicit runtime responses replace the fallback but extend documented responses`() {
        val document = openApiDocument(version = "v1") { config ->
            config.registerPlugin(OpenApiPlugin { it.withHook(RegisteredRoutesHook()) })
            for (method in listOf(HandlerType.POST, HandlerType.GET)) {
                config.routes.addEndpoint(
                    Endpoint.create(method, "/account")
                        .addMetadata(OpenApiMetadata { responses { response("201") { description("Created") } } })
                        .handler { }
                )
            }
        }

        val operations = document.path("paths").path("/account")
        assertThat(operations.at("/get/responses").fieldNames().asSequence().toList()).containsExactly("200", "201")
        assertThat(operations.at("/post/responses").fieldNames().asSequence().toList()).containsExactly("201")
    }

    @Test
    fun `legacy documents share operation exclusions but not foreign component identities`(@TempDir resources: File) {
        val folder = resources.resolve("openapi-plugin").apply { mkdirs() }
        folder.resolve(".index").writeText("openapi-v1.json\nopenapi-v2.json")
        folder.resolve("openapi-v1.json").writeText(
            // language=json
            """{"paths":{"/legacy":{"get":{}}}}"""
        )
        folder.resolve("openapi-v2.json").writeText("{}")
        val legacy = resources.toURI().toURL()
        val current = CompiledRoutes::class.java.protectionDomain.codeSource.location

        URLClassLoader(arrayOf(legacy, current), null).use { loader ->
            val v2 = OpenApiDocuments.load(loader).getValue("v2")
            assertThat(v2.declaredOperations).contains("get /internal", "get /legacy")
        }
        URLClassLoader(arrayOf(current, legacy), null).use { loader ->
            val v2 = OpenApiDocuments.load(loader).getValue("v2")
            assertThat(v2.declaredOperations).contains("get /internal").doesNotContain("get /legacy")
        }
    }

    @OpenApiName("User")
    private class Administrator(val adminId: Int)

    private fun withRuntimeResponse(
        type: Class<*>,
        loader: ClassLoader = CompiledRoutes::class.java.classLoader,
        check: (String) -> Unit,
    ) {
        val app = Javalin.start { config ->
            config.jetty.port = 0
            config.registerPlugin(OpenApiPlugin { it.withResourceClassLoader(loader).withHook(RegisteredRoutesHook()) })
            config.routes.addEndpoint(
                Endpoint.create(HandlerType.GET, "/admin")
                    .addMetadata(OpenApiMetadata {
                        responses {
                            response("200") {
                                content { mediaType("application/json") { schema(type) } }
                            }
                        }
                    })
                    .handler { }
            )
            config.routes.exception(IllegalStateException::class.java) { error, ctx ->
                ctx.status(500).result(error.message.orEmpty())
            }
        }

        try {
            check("http://localhost:${app.port()}/openapi")
        } finally {
            app.stop()
        }
    }

    @Test
    fun `runtime metadata can reuse the same compiled component`() {
        withRuntimeResponse(User::class.java) { url ->
            val result = Unirest.get("$url?v=v1").asString()
            assertThat(result.status).isEqualTo(200)
            val doc = jsonMapper.readTree(result.body)
            assertThat(doc.at("/components/schemas/User/properties").has("id")).isTrue()
            assertThat(result.body).doesNotContain(User::class.java.name)
        }
    }

    @Test
    fun `a preceding empty module does not hide compiled component identities`(@TempDir resources: File) {
        val folder = resources.resolve("openapi-plugin").apply { mkdirs() }
        folder.resolve(".index").writeText("")
        folder.resolve("openapi-v1.json").writeText("{}")
        val current = CompiledRoutes::class.java.protectionDomain.codeSource.location

        URLClassLoader(arrayOf(resources.toURI().toURL(), current), null).use { loader ->
            withRuntimeResponse(Administrator::class.java, loader) { url ->
                val failed = Unirest.get("$url?v=v1").asString()
                assertThat(failed.status).isEqualTo(500)
                assertThat(failed.body).contains(User::class.java.name, Administrator::class.java.canonicalName, "@OpenApiName")

                val unaffected = Unirest.get("$url?v=v2").asString()
                assertThat(unaffected.status).isEqualTo(200)
                assertThat(jsonMapper.readTree(unaffected.body).at("/components/schemas/User/properties").has("adminId")).isTrue()
            }
        }
    }
}
