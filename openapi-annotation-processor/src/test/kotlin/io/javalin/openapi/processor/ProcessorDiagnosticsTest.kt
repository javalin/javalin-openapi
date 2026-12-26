package io.javalin.openapi.processor

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import javax.annotation.processing.ProcessingEnvironment
import javax.annotation.processing.Processor
import javax.tools.Diagnostic
import javax.tools.DiagnosticCollector
import javax.tools.JavaFileObject
import javax.tools.SimpleJavaFileObject
import javax.tools.ToolProvider

internal class ProcessorDiagnosticsTest {

    @Test
    fun should_warn_when_content_mime_type_cannot_be_resolved() {
        val diagnostics = compile(
            """
            package app;

            import io.javalin.openapi.OpenApi;
            import io.javalin.openapi.OpenApiContent;
            import io.javalin.openapi.OpenApiResponse;

            class UnresolvedContentRoute {
                @OpenApi(
                    path = "/unresolved",
                    responses = {
                        @OpenApiResponse(status = "200", content = { @OpenApiContent() })
                    }
                )
                public void route() {
                }
            }
            """.trimIndent()
        )

        assertThat(diagnostics)
            .filteredOn { it.kind == Diagnostic.Kind.WARNING }
            .anySatisfy {
                assertThat(it.lineNumber).isPositive()
                assertThat(it.getMessage(null)).contains("OpenApi generator cannot find matching mime type defined")
            }
    }

    @Test
    fun should_emit_compact_debug_trace() {
        val diagnostics = compile(
            sourceCode =
                """
                package app;

                import io.javalin.openapi.OpenApi;
                import io.javalin.openapi.OpenApiContent;
                import io.javalin.openapi.OpenApiResponse;

                class DebugRoute {
                    @OpenApi(
                        path = "/debug",
                        responses = {
                            @OpenApiResponse(status = "200", content = { @OpenApiContent(from = DebugDto.class) })
                        }
                    )
                    public void route() {
                    }
                }

                class DebugDto {
                    public String getName() {
                        return "";
                    }
                }
                """.trimIndent(),
            processor =
                object : OpenApiAnnotationProcessor() {
                    override fun init(processingEnv: ProcessingEnvironment) {
                        super.init(processingEnv)
                        context.configuration.debug = true
                    }
                },
        )
        val notes = diagnostics
            .filter { it.kind == Diagnostic.Kind.NOTE }
            .map { it.getMessage(null) }

        assertThat(notes)
            .contains(
                "OpenApi | Debug mode enabled",
                "OpenApi | Generating schema for app.DebugDto",
                "OpenApi | Resolved 1 properties for app.DebugDto: name",
            )
    }

    @Test
    fun should_apply_custom_type_names_without_a_package() {
        val diagnostics = compile(
            sourceCode =
                """
                import io.javalin.openapi.OpenApi;
                import io.javalin.openapi.OpenApiContent;
                import io.javalin.openapi.OpenApiName;
                import io.javalin.openapi.OpenApiResponse;

                @OpenApiName("Renamed")
                class Original {
                }

                class DefaultPackageRoute {
                    @OpenApi(
                        path = "/renamed",
                        responses = {
                            @OpenApiResponse(status = "200", content = { @OpenApiContent(from = Original.class) })
                        }
                    )
                    public void route() {
                    }
                }
                """.trimIndent(),
            processor =
                object : OpenApiAnnotationProcessor() {
                    override fun init(processingEnv: ProcessingEnvironment) {
                        super.init(processingEnv)
                        context.configuration.debug = true
                    }
                },
        )

        assertThat(diagnostics.map { it.getMessage(null) })
            .contains("OpenApi | Generating schema for Renamed")
    }

    @ParameterizedTest
    @CsvSource("internal beta, internal-beta, share the filename", "default, bad%, Invalid OpenAPI version")
    fun should_preserve_previous_output_on_invalid_versions(first: String, second: String, message: String, @TempDir output: Path) {
        compile("""@io.javalin.openapi.OpenApi(path="/original") class Routes {}""", output = output)
        val document = output.resolve("openapi-plugin/openapi-default.json")
        val original = Files.readString(document)

        val diagnostics = compile(
            """
            import io.javalin.openapi.OpenApi;
            @OpenApi(path="/a", versions="$first")
            @OpenApi(path="/b", versions="$second")
            class Routes {}
            """.trimIndent(),
            output = output,
            success = false,
        )

        assertThat(diagnostics.any { it.getMessage(null).contains(message) }).isTrue()
        assertThat(Files.readString(document)).isEqualTo(original)
        assertThat(Files.readString(output.resolve("openapi-plugin/.index"))).isEqualTo("openapi-default.json")
    }

    @Test
    fun should_locate_missing_content_property_types() {
        val diagnostics = compile(
            """
            import io.javalin.openapi.*;
            @OpenApi(path="/a", responses=@OpenApiResponse(status="200", content=@OpenApiContent(
                mimeType="application/json", properties=@OpenApiContentProperty(name="payload"))))
            class Routes {}
            """.trimIndent(),
            success = false,
        )
        assertThat(diagnostics).anySatisfy {
            assertThat(it.getMessage(null)).contains("payload", "type or from")
            assertThat(it.lineNumber).isPositive()
        }
    }

    @Test
    fun should_reject_conflicting_template_names() {
        val diagnostics = compile(
            """
            import io.javalin.openapi.*;
            @OpenApi(path="/items/{id}")
            @OpenApi(path="/items/{number}", methods=HttpMethod.POST)
            class Routes {}
            """.trimIndent(),
            success = false,
        )
        assertThat(diagnostics.any { it.getMessage(null).contains("Conflicting path") }).isTrue()
    }

    private fun compile(
        sourceCode: String,
        processor: Processor = OpenApiAnnotationProcessor(),
        success: Boolean = true,
        output: Path = Files.createTempDirectory("openapi-processor"),
    ): List<Diagnostic<out JavaFileObject>> {
        val compiler = requireNotNull(ToolProvider.getSystemJavaCompiler()) { "A JDK is required (no system Java compiler)" }
        val diagnostics = DiagnosticCollector<JavaFileObject>()
        val source = object : SimpleJavaFileObject(URI.create("string:///app/TestRoute.java"), JavaFileObject.Kind.SOURCE) {
            override fun getCharContent(ignoreEncodingErrors: Boolean): CharSequence = sourceCode
        }
        val options = listOf(
            "-classpath", System.getProperty("java.class.path"),
            "-d", output.toString(),
            "-s", output.resolve("generated").toString(),
        )
        val task = compiler.getTask(null, null, diagnostics, options, null, listOf(source))
        task.setProcessors(listOf(processor))

        assertThat(task.call()).isEqualTo(success)
        return diagnostics.diagnostics
    }

}
