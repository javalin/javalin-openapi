package io.javalin.openapi

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.URL
import java.net.URLClassLoader

internal class OpenApiLoaderTest {

    @Test
    fun `a child first loader keeps its preferred document`(@TempDir directory: File) {
        val parent = module(directory, "parent", "v1")
        val child = module(directory, "child", "v1")
        URLClassLoader(arrayOf(parent.toURI().toURL()), null).use { parentLoader ->
            val loader = object : URLClassLoader(arrayOf(child.toURI().toURL()), parentLoader) {
                override fun getResource(name: String): URL? =
                    findResource(name) ?: super.getResource(name)
            }
            loader.use {
                val documents = OpenApiLoader(it)
                assertThat(documents.loadVersion("v1")).isEqualTo("child")
                assertThat(documents.loadOpenApiSchemes()).containsExactlyEntriesOf(mapOf("v1" to "child"))
            }
        }
    }

    @Test
    fun `a legacy default document is available without an index`(@TempDir directory: File) {
        val folder = directory.resolve("openapi-plugin").apply { mkdirs() }
        folder.resolve("openapi-default.json").writeText("legacy")
        URLClassLoader(arrayOf(directory.toURI().toURL()), null).use { loader ->
            val load = OpenApiLoader(loader)::loadOpenApiSchemes
            assertThat(load()).containsExactlyEntriesOf(mapOf("default" to "legacy"))
        }
    }

    @Test
    fun `explicit versions use the index of the module supplying the document`(@TempDir directory: File) {
        val first = module(directory, "v1", "v1")
        val second = module(directory, "v2", "v2")
        first.resolve("openapi-plugin/openapi-v2.json").writeText("stale")

        URLClassLoader(arrayOf(first.toURI().toURL(), second.toURI().toURL()), null).use { loader ->
            val documents = OpenApiLoader(loader)
            assertThat(documents.loadVersion("v1")).isEqualTo("v1")
            assertThat(documents.loadVersion("v2")).isEqualTo("v2")
            assertThat(documents.loadOpenApiSchemes()).containsExactlyEntriesOf(mapOf("v1" to "v1"))
        }
    }

    @Test
    fun `an empty index hides only its own stale documents`(@TempDir directory: File) {
        val app = module(directory, "app", "default")
        val library = module(directory, "library", "default")
        app.resolve("openapi-plugin/.index").writeText("")
        library.resolve("openapi-plugin/.index").appendText("\nopenapi-v1.json")
        library.resolve("openapi-plugin/openapi-v1.json").writeText("versioned")

        URLClassLoader(arrayOf(app.toURI().toURL(), library.toURI().toURL()), null).use { loader ->
            val documents = OpenApiLoader(loader)
            assertThat(documents.loadVersions()).containsExactly("default", "v1")
            assertThat(documents.loadOpenApiSchemes()).containsExactlyEntriesOf(mapOf("default" to "library", "v1" to "versioned"))
        }
    }

    @Test
    fun `standalone schemas come from the module with the live index`(@TempDir directory: File) {
        val app = directory.resolve("app")
        val library = directory.resolve("library")
        for (root in listOf(app, library)) {
            val schemas = root.resolve("json-schemes").apply { mkdirs() }
            schemas.resolve("index").writeText("example.User")
            schemas.resolve("example.User").writeText(root.name)
        }
        app.resolve("json-schemes/index").writeText("")

        URLClassLoader(arrayOf(app.toURI().toURL(), library.toURI().toURL()), null).use { loader ->
            val schema = JsonSchemaLoader().loadGeneratedSchemes(loader).single()
            assertThat(schema.name).isEqualTo("example.User")
            assertThat(schema.getContentAsString()).isEqualTo("library")
        }
    }

    private fun module(directory: File, name: String, version: String): File {
        val root = directory.resolve(name)
        val resources = root.resolve("openapi-plugin")
        resources.mkdirs()
        resources.resolve(".index").writeText("openapi-$version.json")
        resources.resolve("openapi-$version.json").writeText(name)
        return root
    }
}
