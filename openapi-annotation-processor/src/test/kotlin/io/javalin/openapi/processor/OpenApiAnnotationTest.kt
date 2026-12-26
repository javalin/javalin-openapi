@file:Suppress("unused")

package io.javalin.openapi.processor

import io.javalin.openapi.HttpMethod
import io.javalin.openapi.OpenApi
import io.javalin.openapi.OpenApiCallback
import io.javalin.openapi.OpenApiContent
import io.javalin.openapi.OpenApiLoader
import io.javalin.openapi.OpenApiOperation
import io.javalin.openapi.OpenApiRequestBody
import io.javalin.openapi.OpenApiResponse
import io.javalin.openapi.processor.specification.OpenApiAnnotationProcessorSpecification
import io.javalin.openapi.schema.OpenApiDocuments
import net.javacrumbs.jsonunit.assertj.JsonAssertions.json
import net.javacrumbs.jsonunit.assertj.assertThatJson
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import java.net.URI
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import javax.annotation.processing.AbstractProcessor
import javax.annotation.processing.RoundEnvironment
import javax.lang.model.SourceVersion
import javax.lang.model.element.TypeElement
import javax.tools.JavaFileObject
import javax.tools.SimpleJavaFileObject
import javax.tools.ToolProvider

internal class OpenApiAnnotationTest : OpenApiAnnotationProcessorSpecification() {

    @OpenApi(
        path = "/",
        versions = ["should_generate_info"]
    )
    @Test
    fun should_generate_info() = withOpenApi("should_generate_info") {
        assertThatJson(it)
            .isObject
            .containsEntry("openapi", "3.1.0")
            .containsEntry("info", json("""{ "title":"", "version": "" }"""))
    }

    @Test
    fun should_infer_only_missing_path_parameters(@TempDir output: Path) {
        compileRoutes(
            output = output,
            replacement = """
                import io.javalin.openapi.*;

                @OpenApi(path = "/users/{id}/files/<path>",
                    pathParams = @OpenApiParam(name = "id", type = Long.class),
                    responses = @OpenApiResponse(status = "200"))
                @OpenApi(path = "/users/{id}/files/<path>", responses = @OpenApiResponse(status = "404"))
                class Files {}
            """.trimIndent()
        )

        val document = Files.readString(output.resolve("openapi-plugin/openapi-default.json"))
        val operation = "$.paths['/users/{id}/files/{path}'].get"
        assertThatJson(document).inPath("$operation.responses").isObject.containsKeys("200", "404")
        val parameters = "$operation.parameters"
        assertThatJson(document).inPath(parameters).isArray.hasSize(2)
        assertThatJson(document).inPath("$parameters[0].schema.type").isEqualTo("integer")
        assertThatJson(document).inPath("$parameters[1]").isObject
            .containsEntry("name", "path")
            .containsEntry("in", "path")
            .containsEntry("required", true)
        assertThatJson(document).inPath("$parameters[1].schema.type").isEqualTo("string")
    }

    @Test
    fun should_inject_the_discriminator_into_the_declared_generic_alternative(@TempDir output: Path) {
        compileRoutes(
            output = output,
            replacement = """
                import io.javalin.openapi.*;

                @OpenApi(path = "/results", responses = @OpenApiResponse(status = "200", content = @OpenApiContent(from = Result.class)))
                class Results {}

                @OneOf(value = {Success.class, Failure.class}, discriminator = @Discriminator(
                    property = @DiscriminatorProperty(name = "kind", type = String.class, injectInMappings = true)))
                interface Result {}

                @DiscriminatorMappingName("success")
                record Success<T>(T data) implements Result {}

                @DiscriminatorMappingName("failure")
                record Failure(String message) implements Result {
                    @OpenApiDescription("Result type")
                    public String getKind() { return "failure"; }
                }
            """.trimIndent()
        )

        val document = Files.readString(output.resolve("openapi-plugin/openapi-default.json"))
        val schemas = "$.components.schemas"
        assertThatJson(document).inPath("$schemas.Result.oneOf[0]['\$ref']").isEqualTo("#/components/schemas/Success")
        assertThatJson(document).inPath("$schemas.Result.discriminator.mapping.success").isEqualTo("#/components/schemas/Success")
        assertThatJson(document).inPath("$schemas.Success.properties.kind.type").isEqualTo("string")
        assertThatJson(document).inPath("$schemas.Failure.properties.kind.description").isEqualTo("Result type")
        assertThatJson(document).inPath("$schemas.Failure.required").isArray.containsExactly("kind")
    }

    @Test
    fun should_keep_interleaved_compilations_independent(@TempDir output: Path, @TempDir nested: Path) {
        val processor = object : OpenApiAnnotationProcessor() {
            override fun process(annotations: Set<TypeElement>, roundEnv: RoundEnvironment): Boolean {
                if (roundEnv.processingOver()) {
                    compileRoutes(nested)
                }
                return super.process(annotations, roundEnv)
            }
        }

        compileRoutes(output = output, processor = processor)
        for (dir in listOf(output, nested)) {
            assertThat(dir.resolve("openapi-plugin/openapi-default.json")).isRegularFile()
            assertThat(dir.resolve("json-schemes/index")).isRegularFile()
        }
    }

    @OpenApi(
        path = "/basic",
        versions = ["should_contain_all_basic_properties_from_openapi_annotation"],
        summary = "Test summary",
        operationId = "Test operation id",
        description = "Test description",
        tags = ["Test tag"],
        deprecated = true,
    )
    @Test
    fun should_contain_all_basic_properties_from_openapi_annotation() = withOpenApi("should_contain_all_basic_properties_from_openapi_annotation") {
        assertThatJson(it)
            .inPath("$.paths['/basic'].get")
            .isObject
            .containsAllEntriesOf(linkedMapOf(
                "tags" to json("['Test tag']"),
                "summary" to "Test summary",
                "description" to "Test description",
                "operationId" to "Test operation id",
                "deprecated" to true,
            ))

        assertThatJson(it)
            .inPath("$.paths['/basic'].get")
            .isObject
            .doesNotContainKey("parameters")
            .doesNotContainKey("security")
    }

    @OpenApi(
        path = "/api/panda/list",
        operationId = OpenApiOperation.AUTO_GENERATE,
        versions = ["should_generate_operation_id_from_path"],
    )
    @Test
    fun should_generate_operation_id_from_path() =
        withOpenApi("should_generate_operation_id_from_path") {
        assertThatJson(it)
            .inPath("$.paths['/api/panda/list'].get.operationId")
            .isString
            .isEqualTo("getApiPandaList")
    }

    @OpenApi(
        path = "/api/panda/{pandaId}/name/<startsWith>",
        operationId = OpenApiOperation.AUTO_GENERATE,
        versions = ["should_generate_operation_id_from_path_with_parameters"],
    )
    @Test
    fun should_generate_operation_id_from_path_with_parameters() =
        withOpenApi("should_generate_operation_id_from_path_with_parameters") {
        assertThatJson(it)
            .inPath("$.paths['/api/panda/{pandaId}/name/{startsWith}'].get.operationId")
            .isString
            .isEqualTo("getApiPandaByPandaIdNameByStartsWith")
    }

    @OpenApi(
        path = "/api/cat/{cat-id}",
        operationId = OpenApiOperation.AUTO_GENERATE,
        versions = ["should_generate_operation_id_from_path_with_hyphenated_parameters"],
    )
    @Test
    fun should_generate_operation_id_from_path_with_hyphenated_parameters() =
        withOpenApi("should_generate_operation_id_from_path_with_hyphenated_parameters") {
        assertThatJson(it)
            .inPath("$.paths['/api/cat/{cat-id}'].get.operationId")
            .isString
            .isEqualTo("getApiCatByCatId")
    }

    @OpenApi(
        path = "/api/panda",
        methods = [HttpMethod.PUT],
        operationId = OpenApiOperation.AUTO_GENERATE,
        versions = ["should_generate_operation_id_from_http_method"],
    )
    @Test
    fun should_generate_operation_id_from_http_method() =
        withOpenApi("should_generate_operation_id_from_http_method") {
        assertThatJson(it)
            .inPath("$.paths['/api/panda'].put.operationId")
            .isString
            .isEqualTo("putApiPanda")
    }

    @OpenApi(
        path = "/vip-accounts/{vip-account-id}",
        operationId = OpenApiOperation.AUTO_GENERATE,
        versions = ["should_generate_operation_id_from_hyphenated_path"],
    )
    @Test
    fun should_generate_operation_id_from_hyphenated_path() =
        withOpenApi("should_generate_operation_id_from_hyphenated_path") {
        assertThatJson(it)
            .inPath("$.paths['/vip-accounts/{vip-account-id}'].get.operationId")
            .isString
            .isEqualTo("getVipAccountsByVipAccountId")
    }

    @OpenApi(
        path = "/callback",
        versions = ["should_generate_callback"],
        callbacks = [
            OpenApiCallback(
                name = "onData",
                url = "{${'$'}request.body#/url}/callback",
                method = HttpMethod.POST,
                summary = "Test summary",
                description = "Test description",
                requestBody = OpenApiRequestBody(
                    content = [OpenApiContent(from = String::class)]
                ),
                responses = [
                    OpenApiResponse(status = "200", content = [OpenApiContent(from = String::class)])
                ]
            )
        ]
    )
    @Test
    fun should_generate_callback() = withOpenApi("should_generate_callback") {
        assertThatJson(it)
            .inPath("$.paths['/callback'].get.callbacks")
            .isObject
            .isEqualTo(json("""{
                "onData": {
                    "{${'$'}request.body#/url}/callback": {
                        "post": {
                            "summary": "Test summary",
                            "description": "Test description",
                            "requestBody": {
                                "content": {
                                    "text/plain": {
                                        "schema": {
                                            "type": "string"
                                        }
                                    }
                                }
                            },
                            "responses": {
                                "200": {
                                    "description": "OK",
                                    "content": {
                                        "text/plain": {
                                            "schema": {
                                                "type": "string"
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }"""))
    }

    @Test
    fun should_process_java_repeatable_open_api_annotations(@TempDir output: Path) {
        compileRoutes(output)

        val document = Files.readString(output.resolve("openapi-plugin/openapi-default.json"))
        assertThatJson(document).inPath("$.paths").isObject
            .containsKey("/first")
            .containsKey("/second")
        assertThatJson(document).inPath("$.paths['/first']").isObject.containsKey("get")
        assertThatJson(document).inPath("$.paths['/second']").isObject.containsKey("post")
        assertThatJson(document).inPath("$.paths['/first'].get.security").isArray.hasSize(1)
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun should_include_routes_and_standalone_schemas_from_later_rounds(generatorFirst: Boolean, @TempDir output: Path) {
        val generator = object : AbstractProcessor() {
            override fun getSupportedAnnotationTypes() = setOf("app.Generate")
            override fun getSupportedSourceVersion() = SourceVersion.latestSupported()

            override fun process(annotations: Set<TypeElement>, roundEnv: RoundEnvironment): Boolean {
                if (annotations.isNotEmpty()) {
                    processingEnv.filer.createSourceFile("app.Later").openWriter().use {
                        it.write(
                            """
                            package app;
                            import io.javalin.openapi.*;

                            @OpenApi(path = "/later", versions = {"default", "v2"},
                                responses = @OpenApiResponse(status = "200", content = @OpenApiContent(from = Shape.class)))
                            @JsonSchema
                            class Later {
                                public int getId() { return 1; }
                            }

                            @DiscriminatorMappingName("square")
                            class Square implements Shape {
                                public int getLength() { return 1; }
                            }
                            """.trimIndent()
                        )
                    }
                }
                return true
            }
        }
        compileRoutes(
            output = output,
            generator = generator,
            generatorFirst = generatorFirst,
            compilerOptions = listOf("-Xlint:processing", "-Werror"),
            replacement = """
                import io.javalin.openapi.*;

                @interface Generate {}
                @OneOf({}) interface Shape {}

                @Generate
                @JsonSchema
                @OpenApi(path = "/first", responses = @OpenApiResponse(status = "200", content = @OpenApiContent(from = Later.class)))
                @OpenApi(path = "/second")
                class RepeatableRoutes {
                    public Later getLater() { return null; }

                    @OpenApi(path = "/method",
                        queryParams = @OpenApiParam(name = "item", type = Later.class),
                        responses = @OpenApiResponse(status = "200", content = @OpenApiContent(from = Later.class)))
                    public void method() {}
                }
            """.trimIndent()
        )

        val schema = Files.readString(output.resolve("json-schemes/app.RepeatableRoutes"))
        assertThatJson(schema).inPath("$.properties.later.properties.id.type").isEqualTo("integer")
        val document = Files.readString(output.resolve("openapi-plugin/openapi-default.json"))
        assertThatJson(document).inPath("$.paths").isObject.containsKeys("/first", "/second", "/later")
        val operation = "$.paths['/method'].get"
        assertThatJson(document).inPath("$operation.parameters[0].content['application/json'].schema['\$ref']").isEqualTo("#/components/schemas/Later")
        assertThatJson(document).inPath("$operation.responses['200'].content['application/json'].schema['\$ref']").isEqualTo("#/components/schemas/Later")
        assertThatJson(document).inPath("$.components.schemas.Later.properties.id.type").isEqualTo("integer")
        assertThatJson(document).inPath("$.components.schemas.Shape.oneOf[0]['\$ref']").isEqualTo("#/components/schemas/Square")
        assertThat(Files.readAllLines(output.resolve("openapi-plugin/.index"))).containsExactly("openapi-default.json", "openapi-v2.json")
        assertThat(Files.readAllLines(output.resolve("json-schemes/index"))).containsExactly("app.RepeatableRoutes", "app.Later")
    }

    @Test
    fun should_preserve_generated_documents_when_only_an_unrelated_class_is_compiled(@TempDir output: Path) {
        compileRoutes(output)
        compileRoutes(output = output, replacement = "class Helper {}")

        assertThat(Files.readAllLines(output.resolve("json-schemes/index"))).containsExactly("app.RepeatableRoutes")
        URLClassLoader(arrayOf(output.toUri().toURL()), null).use { loader ->
            val document = OpenApiDocuments.load(loader).getValue("default")
            assertThat(document.hasOperation("/first", "get")).isTrue()
            assertThat(document.declaredOperations).contains("get /hidden")
        }
    }

    @Test
    fun should_preserve_pre_upgrade_indexes_on_an_unrelated_compile(@TempDir output: Path) {
        compileRoutes(output)
        Files.delete(output.resolve("openapi-plugin/.metadata"))

        compileRoutes(output = output, replacement = "class Helper {}")

        assertThat(Files.readAllLines(output.resolve("json-schemes/index"))).containsExactly("app.RepeatableRoutes")
        assertThat(Files.readAllLines(output.resolve("openapi-plugin/.index"))).containsExactly("openapi-default.json")
    }

    @Test
    fun should_retain_other_owners_when_recompiling_one_route(@TempDir output: Path) {
        val first = """@OpenApi(path = "/first") @JsonSchema class First {}"""
        val second = """@OpenApi(path = "/second") @JsonSchema class Second {}"""
        val imports = "import io.javalin.openapi.*;"
        compileRoutes(output = output, replacement = "$imports $first $second")
        compileRoutes(output = output, replacement = "$imports " + first.replace("/first", "/updated"))

        val index = output.resolve("json-schemes/index")
        assertThat(Files.readAllLines(index)).containsExactlyInAnyOrder("app.First", "app.Second")
        val document = output.resolve("openapi-plugin/openapi-default.json")
        assertThatJson(Files.readString(document)).inPath("$.paths").isObject.containsOnlyKeys("/updated", "/second")

        compileRoutes(output = output, replacement = "class First {}")
        assertThat(Files.readAllLines(index)).containsExactly("app.Second")
        assertThatJson(Files.readString(document)).inPath("$.paths").isObject.containsOnlyKeys("/second")
    }

    @Test
    fun should_drop_deleted_classes_and_publish_subsequent_edits(@TempDir output: Path) {
        val first = """import io.javalin.openapi.*; @OpenApi(path = "/first") @JsonSchema class First {}"""
        val second = """@OpenApi(path = "/second") @JsonSchema class Second {}"""
        compileRoutes(output = output, replacement = "$first $second")
        Files.delete(output.resolve("app/Second.class"))

        for (path in listOf("/updated", "/latest")) {
            compileRoutes(output = output, replacement = first.replace("/first", path))

            val document = Files.readString(output.resolve("openapi-plugin/openapi-default.json"))
            assertThatJson(document).inPath("$.paths").isObject.containsOnlyKeys(path)
            assertThat(Files.readAllLines(output.resolve("json-schemes/index"))).containsExactly("app.First")
        }
    }

    @Test
    fun should_rebuild_discriminator_mappings_when_only_another_route_changes(@TempDir output: Path) {
        val first = """import io.javalin.openapi.*; @OpenApi(path = "/first") class First {}"""
        val shapes = """
            @OpenApi(path = "/shapes", responses = @OpenApiResponse(status = "200",
                content = @OpenApiContent(from = Shape.class)))
            class Shapes {}

            @OneOf({}) interface Shape {}
            @DiscriminatorMappingName("square") class Square implements Shape {}
        """.trimIndent()
        compileRoutes(output = output, replacement = "$first $shapes")
        compileRoutes(output = output, replacement = first.replace("/first", "/updated"))

        val document = Files.readString(output.resolve("openapi-plugin/openapi-default.json"))
        assertThatJson(document).inPath("$.paths").isObject.containsOnlyKeys("/updated", "/shapes")
        assertThatJson(document).inPath("$.components.schemas.Shape.oneOf[0]['\$ref']").isEqualTo("#/components/schemas/Square")
    }

    @Test
    fun should_claim_schema_annotations_under_strict_javac(@TempDir output: Path) {
        compileRoutes(
            output = output,
            replacement = "@io.javalin.openapi.JsonSchema class Model {}",
            compilerOptions = listOf("-Xlint:processing", "-Werror"),
        )

        assertThat(output.resolve("json-schemes/app.Model")).isRegularFile()
    }

    @Test
    fun should_write_utf8_metadata_independently_of_the_java_source_encoding(@TempDir output: Path) {
        compileRoutes(
            output = output,
            replacement = """@io.javalin.openapi.OpenApi(path = "/caf\u00e9", ignore = true) class Cafe {}""",
            compilerOptions = listOf("-encoding", "ISO-8859-1"),
        )

        URLClassLoader(arrayOf(output.toUri().toURL()), null).use { loader ->
            val document = OpenApiDocuments.load(loader).getValue("default")
            assertThat(document.declaredOperations).contains("get /caf\u00e9")
        }
    }

    @Test
    fun should_clear_indexes_when_the_last_document_is_removed(@TempDir output: Path) {
        compileRoutes(output)
        compileRoutes(output = output, replacement = "class RepeatableRoutes {}")

        assertThat(Files.readString(output.resolve("json-schemes/index"))).isEmpty()
        URLClassLoader(arrayOf(output.toUri().toURL()), null).use { loader ->
            assertThat(OpenApiLoader(loader).loadVersion("default")).isNull()
            assertThat(OpenApiLoader(loader).loadOpenApiSchemes()).containsExactlyEntriesOf(mapOf("default" to "{}"))
        }
    }

    private fun compileRoutes(
        output: Path,
        processor: OpenApiAnnotationProcessor = OpenApiAnnotationProcessor(),
        replacement: String? = null,
        generator: AbstractProcessor? = null,
        generatorFirst: Boolean = false,
        compilerOptions: List<String> = emptyList(),
    ) {
        val compiler = requireNotNull(ToolProvider.getSystemJavaCompiler()) { "A JDK is required (no system Java compiler)" }
        val source = object : SimpleJavaFileObject(URI.create("string:///app/RepeatableRoutes.java"), JavaFileObject.Kind.SOURCE) {
            override fun getCharContent(ignoreEncodingErrors: Boolean): CharSequence =
                replacement?.let { "package app; $it" } ?: """
                package app;

                import io.javalin.openapi.HttpMethod;
                import io.javalin.openapi.OpenApi;

                @io.javalin.openapi.JsonSchema
                @OpenApi(path = "/hidden", ignore = true)
                class RepeatableRoutes {
                    @OpenApi(path = "/first", methods = HttpMethod.GET,
                        queryParams = @io.javalin.openapi.OpenApiParam(name = "q"),
                        security = @io.javalin.openapi.OpenApiSecurity(name = "token"))
                    @io.javalin.openapi.OpenApis({@OpenApi(path = "/second", methods = HttpMethod.POST)})
                    public void routes() {
                    }
                }
                """.trimIndent()
        }
        val options = listOf(
            "-classpath", System.getProperty("java.class.path") + File.pathSeparator + output,
            "-d", output.toString(),
            "-s", output.resolve("generated").toString(),
        ) + compilerOptions
        val task = compiler.getTask(null, null, null, options, null, listOf(source))
        val processors = listOf(processor, OpenApiAnnotationClaimer())
        task.setProcessors(
            when {
                generator == null -> processors
                generatorFirst -> listOf(generator) + processors
                else -> processors + generator
            }
        )
        assertThat(task.call()).isTrue()
    }

}
