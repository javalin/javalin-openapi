package io.javalin.openapi.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.processing.SymbolProcessorProvider
import com.google.devtools.ksp.symbol.KSAnnotated
import com.tschuchort.compiletesting.CompilationResult
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import com.tschuchort.compiletesting.kspSourcesDir
import com.tschuchort.compiletesting.symbolProcessorProviders
import com.tschuchort.compiletesting.useKsp2
import io.javalin.openapi.experimental.processor.shared.jsonMapper
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCompilerApi::class)
class OpenApiSymbolProcessorTest {

    @Test
    fun `writes a json-scheme resource for a JsonSchema type via the shared generator`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "Widget.kt",
                """
                package app
                import io.javalin.openapi.JsonSchema
                @JsonSchema
                class Widget(val name: String, val size: Int)
                """.trimIndent()
            )
        )

        val doc = compilation.generatedJson("app.Widget")
        assertThat(doc.path("type").asText()).isEqualTo("object")
        assertThat(doc.path("properties").path("name").path("type").asText()).isEqualTo("string")
        assertThat(doc.path("properties").path("size").path("type").asText()).isEqualTo("integer")
        assertThat(doc.path("properties").path("size").path("format").asText()).isEqualTo("int32")
    }

    @Test
    fun `writes an openapi document for an OpenApi route via the shared generator`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "Routes.kt",
                """
                package app
                import io.javalin.openapi.HttpMethod
                import io.javalin.openapi.OpenApiStatus
                import io.javalin.openapi.OpenApi
                import io.javalin.openapi.OpenApiContent
                import io.javalin.openapi.OpenApiResponse

                class Account(val id: String, val age: Int)

                class Routes {
                    @OpenApi(
                        path = "/account",
                        methods = [HttpMethod.GET],
                        responses = [OpenApiResponse(status = OpenApiStatus.OK, content = [OpenApiContent(from = Account::class)])]
                    )
                    fun getAccount() {}
                }
                """.trimIndent()
            )
        )

        val doc = compilation.generatedJson("openapi-default.json")
        assertThat(doc.path("openapi").asText()).isEqualTo("3.1.0")

        val operation = doc.path("paths").path("/account").path("get")
        assertThat(operation.isMissingNode).isFalse()

        assertThat(operation.path("responses").path("200").path("description").asText()).isEqualTo("OK")

        val schemaRef = operation.path("responses").path("200").path("content").path("application/json").path("schema").path("\$ref").asText()
        assertThat(schemaRef).isEqualTo("#/components/schemas/Account")

        val account = doc.path("components").path("schemas").path("Account")
        assertThat(account.path("type").asText()).isEqualTo("object")
        assertThat(account.at("/properties/id/type").asText()).isEqualTo("string")
        assertThat(account.at("/properties/age/type").asText()).isEqualTo("integer")
    }

    class ClasspathUser(val id: String, val age: Int, val tags: List<String>)

    @Test
    fun `resolves component properties from a precompiled Kotlin class`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "Users.kt",
                """
                package app
                import io.javalin.openapi.*
                import io.javalin.openapi.ksp.OpenApiSymbolProcessorTest.ClasspathUser

                @OpenApi(
                    path = "/users",
                    responses = [OpenApiResponse(status = "200", content = [OpenApiContent(from = ClasspathUser::class)])]
                )
                class Users
                """.trimIndent()
            )
        )

        val user = compilation.generatedJson("openapi-default.json").at("/components/schemas/ClasspathUser")
        assertThat(user.path("type").asText()).isEqualTo("object")
        val properties = user.path("properties")
        assertThat(properties.at("/id/type").asText()).isEqualTo("string")
        assertThat(properties.at("/age/type").asText()).isEqualTo("integer")
        assertThat(properties.at("/age/format").asText()).isEqualTo("int32")
        assertThat(properties.at("/tags/type").asText()).isEqualTo("array")
        assertThat(properties.at("/tags/items/type").asText()).isEqualTo("string")
    }

    @Test
    fun `writes every repeated OpenApi route on the same declaration`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "RepeatedRoutes.kt",
                """
                package app
                import io.javalin.openapi.HttpMethod
                import io.javalin.openapi.OpenApi

                class Routes {
                    @OpenApi(path = "/first", methods = [HttpMethod.GET])
                    @OpenApi(path = "/second", methods = [HttpMethod.POST])
                    fun routes() {}
                }
                """.trimIndent()
            )
        )

        val paths = compilation.generatedJson("openapi-default.json").path("paths")
        assertThat(paths.path("/first").path("get").isMissingNode).isFalse()
        assertThat(paths.path("/second").path("post").isMissingNode).isFalse()
    }

    @Test
    fun `auto-discovers discriminator subtypes via DiscriminatorMappingName`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "Shapes.kt",
                """
                package app
                import io.javalin.openapi.Discriminator
                import io.javalin.openapi.DiscriminatorMappingName
                import io.javalin.openapi.DiscriminatorProperty
                import io.javalin.openapi.HttpMethod
                import io.javalin.openapi.OneOf
                import io.javalin.openapi.OpenApi
                import io.javalin.openapi.OpenApiContent
                import io.javalin.openapi.OpenApiResponse
                import io.javalin.openapi.OpenApiStatus

                @OneOf(discriminator = Discriminator(property = DiscriminatorProperty(name = "type", type = String::class, injectInMappings = true)))
                sealed interface Shape

                @DiscriminatorMappingName("circle")
                data class Circle(val radius: Int) : Shape

                @DiscriminatorMappingName("square")
                data class Square(val side: Int) : Shape

                data class ShapeEnvelope(val direct: Circle, val shape: Shape)

                class Shapes {
                    @OpenApi(
                        path = "/shape",
                        methods = [HttpMethod.GET],
                        responses = [OpenApiResponse(status = OpenApiStatus.OK, content = [OpenApiContent(from = ShapeEnvelope::class)])]
                    )
                    fun shape() {}
                }
                """.trimIndent()
            )
        )

        val shape = compilation.generatedJson("openapi-default.json").path("components").path("schemas").path("Shape")

        val refs = shape.path("oneOf").map { it.path("\$ref").asText() }
        assertThat(refs).containsExactlyInAnyOrder(
            "#/components/schemas/Circle",
            "#/components/schemas/Square",
        )

        assertThat(shape.path("discriminator").path("propertyName").asText()).isEqualTo("type")
        assertThat(shape.path("discriminator").path("mapping").path("circle").asText()).isEqualTo("#/components/schemas/Circle")
        assertThat(shape.path("discriminator").path("mapping").path("square").asText()).isEqualTo("#/components/schemas/Square")
        assertThat(
            compilation.generatedJson("openapi-default.json")
                .path("components")
                .path("schemas")
                .path("Circle")
                .path("properties")
                .path("type")
                .path("type")
                .asText()
        ).isEqualTo("string")
    }

    @Test
    fun `uses source names for JsonSchema resources when OpenApiName overrides the schema name`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "Renamed.kt",
                """
                package app
                import io.javalin.openapi.JsonSchema
                import io.javalin.openapi.OpenApiName

                @JsonSchema
                @OpenApiName("Renamed")
                class Original(val value: String)
                """.trimIndent()
            )
        )

        assertThat(compilation.generatedJson("app.Original").path("properties").has("value")).isTrue()
        assertThat(compilation.generatedFile("index").readText()).isEqualTo("app.Original")
    }

    @Test
    fun `keeps primitive redirects required`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "Redirect.kt",
                """
                package app
                import io.javalin.openapi.HttpMethod
                import io.javalin.openapi.OpenApi
                import io.javalin.openapi.OpenApiContent
                import io.javalin.openapi.OpenApiPropertyType
                import io.javalin.openapi.OpenApiResponse
                import io.javalin.openapi.OpenApiStatus
                import java.time.Instant

                class Redirect(@get:OpenApiPropertyType(definedBy = Long::class) val createdAt: Instant)

                class Routes {
                    @OpenApi(
                        path = "/redirect",
                        methods = [HttpMethod.GET],
                        responses = [OpenApiResponse(status = OpenApiStatus.OK, content = [OpenApiContent(from = Redirect::class)])]
                    )
                    fun redirect() {}
                }
                """.trimIndent()
            )
        )

        val redirect = compilation.generatedJson("openapi-default.json").path("components").path("schemas").path("Redirect")
        assertThat(redirect.path("properties").path("createdAt").path("type").asText()).isEqualTo("integer")
        assertThat(redirect.path("required").map { it.asText() }).contains("createdAt")
    }

    @Test
    fun `does not leak inlined sub-schemas from the JsonSchema pass into OpenApi refs`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "Shared.kt",
                """
                package app
                import io.javalin.openapi.HttpMethod
                import io.javalin.openapi.JsonSchema
                import io.javalin.openapi.OpenApi
                import io.javalin.openapi.OpenApiContent
                import io.javalin.openapi.OpenApiResponse
                import io.javalin.openapi.OpenApiStatus

                data class Address(val city: String)

                @JsonSchema
                class Profile(val address: Address)

                data class Account(val address: Address)

                class Routes {
                    @OpenApi(
                        path = "/account",
                        methods = [HttpMethod.GET],
                        responses = [OpenApiResponse(status = OpenApiStatus.OK, content = [OpenApiContent(from = Account::class)])]
                    )
                    fun getAccount() {}
                }
                """.trimIndent()
            )
        )

        val schemas = compilation.generatedJson("openapi-default.json").path("components").path("schemas")
        val addressProperty = schemas.path("Account").path("properties").path("address")

        assertThat(addressProperty.path("\$ref").asText()).isEqualTo("#/components/schemas/Address")
        assertThat(addressProperty.has("properties")).isFalse()
        assertThat(schemas.path("Address").path("properties").path("city").path("type").asText()).isEqualTo("string")
    }

    @Test
    fun `fails loudly for OpenApiByFields only true`() {
        val (_, result) = compileRaw(
            SourceFile.kotlin(
                "FieldsOnly.kt",
                """
                package app
                import io.javalin.openapi.JsonSchema
                import io.javalin.openapi.OpenApiByFields

                @JsonSchema
                @OpenApiByFields(only = true)
                class FieldsOnly(val value: String)
                """.trimIndent()
            )
        )

        assertThat(result.exitCode).isEqualTo(KotlinCompilation.ExitCode.COMPILATION_ERROR)
        assertThat(result.messages).contains("KSP does not support @OpenApiByFields(only = true)")
    }

    @Test
    fun `honors getter-site OpenApiIgnore annotations`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "GetterIgnored.kt",
                """
                package app
                import io.javalin.openapi.JsonSchema
                import io.javalin.openapi.OpenApiIgnore

                @JsonSchema
                class GetterIgnored(@get:OpenApiIgnore val secret: String, val kept: String)
                """.trimIndent()
            )
        )

        val properties = compilation.generatedJson("app.GetterIgnored").path("properties")
        assertThat(properties.has("kept")).isTrue()
        assertThat(properties.has("secret")).isFalse()
    }

    @Test
    fun `does not publish private Kotlin vals as schema properties`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "PrivateDto.kt",
                """
                package app
                import io.javalin.openapi.JsonSchema

                @JsonSchema
                class PrivateDto(val visible: String, private val secret: String)
                """.trimIndent()
            )
        )

        val properties = compilation.generatedJson("app.PrivateDto").path("properties")
        assertThat(properties.has("visible")).isTrue()
        assertThat(properties.has("secret")).isFalse()
    }

    @Test
    fun `maps ByteArray to binary string schema`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "BytesDto.kt",
                """
                package app
                import io.javalin.openapi.JsonSchema

                @JsonSchema
                class BytesDto(val payload: ByteArray)
                """.trimIndent()
            )
        )

        val payload = compilation.generatedJson("app.BytesDto").path("properties").path("payload")
        assertThat(payload.path("type").asText()).isEqualTo("string")
        assertThat(payload.path("format").asText()).isEqualTo("binary")
    }

    @Test
    fun `deduplicates custom annotation extras across KSP property and getter sources`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "DuplicateCustomAnnotationDto.kt",
                """
                package app
                import io.javalin.openapi.CustomAnnotation
                import io.javalin.openapi.JsonSchema

                @CustomAnnotation
                @Target(AnnotationTarget.PROPERTY, AnnotationTarget.PROPERTY_GETTER)
                annotation class KspExtra(val xDeduped: String)

                @JsonSchema
                class DuplicateCustomAnnotationDto(
                    @KspExtra("property")
                    @get:KspExtra("getter")
                    val value: String
                )
                """.trimIndent()
            )
        )

        val value = compilation.generatedJson("app.DuplicateCustomAnnotationDto")
            .path("properties")
            .path("value")

        assertThat(value.path("xDeduped").asText()).isEqualTo("property")
    }

    @Test
    fun `inherits custom schema annotations from Kotlin superclasses`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "InheritedExtra.kt",
                """
                package app
                import io.javalin.openapi.CustomAnnotation
                import io.javalin.openapi.JsonSchema
                import java.lang.annotation.Inherited

                @Inherited
                @CustomAnnotation
                @Target(AnnotationTarget.CLASS)
                annotation class InheritedExtra(val inherited: String)

                @InheritedExtra("yes")
                open class Parent

                @JsonSchema
                class Child(val name: String) : Parent()
                """.trimIndent()
            )
        )

        val child = compilation.generatedJson("app.Child")
        assertThat(child.path("inherited").asText()).isEqualTo("yes")
    }

    @Test
    fun `includes routes and schemas from later rounds in the documents and indexes`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "InitialRoutes.kt",
                """
                package app
                import io.javalin.openapi.*

                @JsonSchema
                class InitialRoutes(val next: GeneratedRoutes, val shape: Shape) {
                    @OpenApi(
                        path = "/initial",
                        responses = [OpenApiResponse(status = "200", content = [OpenApiContent(from = GeneratedRoutes::class)])]
                    )
                    fun initial() {}
                }

                @OneOf
                interface Shape
                """.trimIndent()
            ),
            providers = mutableListOf(OpenApiSymbolProcessorProvider(), LaterRoundRouteProcessorProvider())
        )

        assertThat(compilation.generatedJson("app.InitialRoutes").at("/properties/shape/oneOf/0/properties/length/type").asText()).isEqualTo("integer")
        assertThat(compilation.generatedJson("app.InitialRoutes").at("/properties/next/type").asText()).isEqualTo("object")
        val document = compilation.generatedJson("openapi-default.json")
        assertThat(document.at("/components/schemas/GeneratedRoutes/properties/id/type").asText()).isEqualTo("integer")
        val paths = document.path("paths")
        assertThat(paths.fieldNames().asSequence().toList()).containsExactlyInAnyOrder("/initial", "/generated")
        assertThat(compilation.generatedJson("openapi-v2.json").path("paths").has("/generated")).isTrue()
        assertThat(compilation.generatedFile(".index").readLines()).containsExactly("openapi-default.json", "openapi-v2.json")
        assertThat(compilation.generatedFile("index").readLines()).containsExactly("app.InitialRoutes", "app.GeneratedRoutes")
        assertThat(compilation.generatedJson("app.GeneratedRoutes").path("type").asText()).isEqualTo("object")
    }

    @Test
    fun `honors JsonSchema requireNonNulls false`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "OptionalSchema.kt",
                """
                package app
                import io.javalin.openapi.JsonSchema

                @JsonSchema(requireNonNulls = false)
                class OptionalSchema(val name: String, val age: Int)
                """.trimIndent()
            )
        )

        val document = compilation.generatedJson("app.OptionalSchema")
        assertThat(document.path("\$schema").asText()).isEqualTo("https://json-schema.org/draft/2020-12/schema")
        assertThat(document.has("required")).isFalse()
        assertThat(document.path("properties").path("name").path("type").asText()).isEqualTo("string")
        assertThat(document.path("properties").path("age").path("type").asText()).isEqualTo("integer")
    }

    @Test
    fun `honors JsonSchema generateResource false`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "DisabledSchema.kt",
                """
                package app
                import io.javalin.openapi.JsonSchema

                @JsonSchema(generateResource = false)
                class DisabledSchema(val ignored: String)

                @JsonSchema(generateResource = false)
                class DisabledCollection : ArrayList<String>()
                """.trimIndent()
            )
        )

        val generatedNames = compilation.kspSourcesDir.walkTopDown().map { it.name }.toList()
        assertThat(generatedNames).doesNotContain("app.DisabledSchema", "app.DisabledCollection")
    }

    @Test
    fun `inlines nested types in standalone JsonSchema resources`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "NestedSchema.kt",
                """
                package app
                import io.javalin.openapi.JsonSchema

                class NestedChild(val value: String)

                @JsonSchema
                class NestedSchema(val child: NestedChild)
                """.trimIndent()
            )
        )

        val child = compilation.generatedJson("app.NestedSchema").path("properties").path("child")
        assertThat(child.path("type").asText()).isEqualTo("object")
        assertThat(child.path("properties").path("value").path("type").asText()).isEqualTo("string")
        assertThat(child.path("required").map { it.asText() }).containsExactly("value")
    }

    @Test
    fun `nullable arguments keep their own components and container item types`() {
        val compilation = compileWithKsp(
            SourceFile.kotlin(
                "Boxes.kt",
                """
                package app
                import io.javalin.openapi.*

                typealias ByName<T> = Map<String, T>
                class Box<T>(val item: T)
                class Dual<A,B>(val second: B)
                class Items(
                    val strict: Box<String>,
                    val optional: Box<String?>,
                    val named: ByName<Int>,
                    val texts: List<String?>,
                    val lookup: Map<String, Int?>,
                    val partial: Dual<*, String>,
                    @get:OpenApiPropertyType(String::class) val redirected: String,
                )
                @OpenApi(path="/items", responses=[OpenApiResponse("200", content=[OpenApiContent(Items::class)])])
                class Route
                """.trimIndent()
            )
        )
        val schemas = compilation.generatedJson("openapi-default.json").at("/components/schemas")
        val properties = schemas.at("/Items/properties")
        assertThat(schemas.at("/Box_String/properties/item/type").asText()).isEqualTo("string")
        assertThat(schemas.at("/Box_Nullable_String/properties/item/type").map { it.asText() }).contains("null")
        assertThat(properties.at("/named/additionalProperties/type").asText()).isEqualTo("integer")
        assertThat(properties.at("/texts/items/type").map { it.asText() }).contains("null")
        assertThat(properties.at("/lookup/additionalProperties/type").map { it.asText() }).contains("null")
        val partial = properties.path("partial").path($$"$ref").asText().substringAfterLast("/")
        assertThat(schemas.path(partial).at("/properties/second/type").asText()).isEqualTo("string")
        assertThat(schemas.at("/Items/required").map { it.asText() }).contains("redirected")
    }

    private fun compileWithKsp(
        vararg sources: SourceFile,
        providers: List<SymbolProcessorProvider> = listOf(OpenApiSymbolProcessorProvider()),
    ): KotlinCompilation {
        val (compilation, result) = compileRaw(*sources, providers = providers)
        check(result.exitCode == KotlinCompilation.ExitCode.OK) { result.messages }
        return compilation
    }

    private fun compileRaw(
        vararg sources: SourceFile,
        providers: List<SymbolProcessorProvider> = listOf(OpenApiSymbolProcessorProvider()),
    ): Pair<KotlinCompilation, CompilationResult> {
        val compilation = KotlinCompilation().apply {
            useKsp2()
            this.sources = sources.toList()
            symbolProcessorProviders = providers.toMutableList()
            inheritClassPath = true
            messageOutputStream = System.out
        }

        return compilation to compilation.compile()
    }

    private fun KotlinCompilation.generatedJson(name: String) =
        jsonMapper.readTree(generatedFile(name).readText())

    private fun KotlinCompilation.generatedFile(name: String) =
        kspSourcesDir.walkTopDown().firstOrNull { it.name == name }
            ?: error("generated file $name not found. Output tree:\n" + kspSourcesDir.walkTopDown().joinToString("\n"))
}

private class LaterRoundRouteProcessorProvider : SymbolProcessorProvider {
    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor =
        LaterRoundRouteProcessor(environment.codeGenerator)
}

private class LaterRoundRouteProcessor(private val codeGenerator: CodeGenerator) : SymbolProcessor {
    private var generated = false

    override fun process(resolver: Resolver): List<KSAnnotated> {
        if (!generated) {
            generated = true
            codeGenerator.createNewFile(Dependencies(aggregating = true), "app", "GeneratedRoutes")
                .use {
                    it.write(
                        """
                        package app

                        import io.javalin.openapi.*

                        @JsonSchema
                        class GeneratedRoutes(val id: Int) {
                            @OpenApi(path = "/generated", methods = [HttpMethod.GET], versions = ["default", "v2"])
                            fun generated() {}
                        }

                        @DiscriminatorMappingName("square")
                        class Square(val length: Int) : Shape
                        """.trimIndent().toByteArray()
                    )
                }
        }

        return emptyList()
    }
}
