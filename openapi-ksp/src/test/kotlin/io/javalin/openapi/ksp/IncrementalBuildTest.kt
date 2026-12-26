package io.javalin.openapi.ksp

import io.javalin.openapi.experimental.processor.shared.jsonMapper
import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.jar.JarFile

class IncrementalBuildTest {

    @Test
    fun `editing one route preserves unchanged routes and JSON schemas in the jar`(@TempDir project: File) {
        project.resolve("settings.gradle").writeText("rootProject.name = 'app'")
        project.resolve("build.gradle").writeText(
            """
            plugins {
                id 'org.jetbrains.kotlin.jvm' version '${System.getProperty("kotlinVersion")}'
                id 'com.google.devtools.ksp' version '${System.getProperty("kspVersion")}'
            }
            repositories { mavenCentral() }
            dependencies {
                def processor = files(processorClasspath.split(File.pathSeparator))
                ksp processor
                implementation processor
            }
            """.trimIndent()
        )
        val sources = project.resolve("src/main/kotlin").apply { mkdirs() }
        sources.resolve("Account.kt").writeText(
            """
            package app
            import io.javalin.openapi.*
            @OpenApi(path = "/account")
            @JsonSchema
            class Account(val id: String)
            """.trimIndent()
        )

        val runner = GradleRunner.create()
            .withProjectDir(project)
            .withArguments(
                "jar", "--max-workers=2", "--gradle-user-home", System.getProperty("gradleHome"),
                "-PprocessorClasspath=${System.getProperty("processorClasspath")}",
            )

        fun checkRoutes(vararg expected: String) {
            runner.build()
            JarFile(project.resolve("build/libs/app.jar")).use { jar ->
                fun resource(path: String): String =
                    jar.getInputStream(requireNotNull(jar.getJarEntry(path)) { "Missing $path" }).bufferedReader().use { it.readText() }

                assertThat(resource("openapi-plugin/.index")).isEqualTo("openapi-default.json")
                val paths = jsonMapper.readTree(resource("openapi-plugin/openapi-default.json")).path("paths")
                assertThat(paths.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*expected)
                val metadata = jsonMapper.readTree(resource("openapi-plugin/.metadata"))
                assertThat(metadata.path("operations").map { it.asText() })
                    .containsExactlyInAnyOrderElementsOf(expected.map { "get $it" })
                assertThat(resource("json-schemes/index")).isEqualTo("app.Account")
                val account = jsonMapper.readTree(resource("json-schemes/app.Account"))
                assertThat(account.at("/properties/id/type").asText()).isEqualTo("string")
            }
        }

        val other = sources.resolve("Other.kt")
        other.writeText("""@io.javalin.openapi.OpenApi(path = "/other") class Other""")
        checkRoutes("/account", "/other")
        other.writeText("""@io.javalin.openapi.OpenApi(path = "/changed") class Other""")
        checkRoutes("/account", "/changed")
        other.writeText("class Other")
        checkRoutes("/account")
    }
}
