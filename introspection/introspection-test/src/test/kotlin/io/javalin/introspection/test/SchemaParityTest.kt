package io.javalin.introspection.test

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import com.tschuchort.compiletesting.kspSourcesDir
import com.tschuchort.compiletesting.symbolProcessorProviders
import com.tschuchort.compiletesting.useKsp2
import io.javalin.openapi.OpenApi
import io.javalin.openapi.dynamic.ReflectionSchemaContext
import io.javalin.openapi.experimental.processor.shared.jsonMapper
import io.javalin.openapi.ksp.OpenApiSymbolProcessorProvider
import io.javalin.openapi.processor.OpenApiAnnotationProcessor
import io.javalin.openapi.schema.OpenApiSchemaGenerator
import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.TestInstance.Lifecycle.PER_CLASS
import java.io.File

@OptIn(ExperimentalCompilerApi::class)
@TestInstance(PER_CLASS)
class SchemaParityTest {

    private val source = SourceFile.kotlin("Models.kt", """
        package parity

        import io.javalin.openapi.*
        import java.util.Optional
        import kotlin.reflect.KClass

        @CustomAnnotation
        annotation class CustomSchema(val nested: NestedValues, val entries: Array<NestedValues>)

        annotation class NestedValues(
            val enabled: Boolean = true,
            val byteValue: Byte = 1,
            val shortValue: Short = 2,
            val intValue: Int = 3,
            val longValue: Long = 4,
            val floatValue: Float = 1.5f,
            val doubleValue: Double = 2.5,
            val letter: Char = 'x',
            val text: String = "  label",
            val type: KClass<*> = Child::class,
            val numbers: IntArray = [1, 2],
        )

        @JsonSchema
        @CustomSchema(nested = NestedValues(), entries = [NestedValues()])
        class CustomValues

        @JsonSchema(requireNonNulls = false)
        class Properties(
            @get:OpenApiName("display_name")
            @get:OpenApiRequired
            val name: String,
            @get:OpenApiIgnore
            val secret: String,
            @get:OpenApiNullable
            val label: String?,
            val values: List<Int>,
            val mapping: Map<String, Int>,
            val child: Child,
        )

        class Child(val id: Int)

        @JsonSchema
        class NullableValues(
            val name: String?,
            val names: List<String>?,
            val lookup: Map<String, Int>?,
            @get:OpenApiNullable(false)
            val strict: String?,
            @get:OpenApiPropertyType(definedBy = String::class, nullability = Nullability.NOT_NULL)
            val forced: String?,
            val present: String,
        )

        @JsonSchema
        class Redirects(
            @get:OpenApiPropertyType(LongArray::class)
            val values: Any?,
            @get:OpenApiPropertyType(Long::class)
            val id: Any?,
        )

        @JsonSchema(requireNonNulls = false)
        class Containers(
            val matrix: List<List<String>>,
            val entries: List<Map<String, Int>>,
            val nested: Array<Array<String>>,
            val children: Page<Child>,
            val labels: Page<String>,
            val pages: Page<Page<Child>>,
            val inherited: ChildPage,
            val tree: Tree<Child>,
        )

        @JsonSchema(generateResource = false, requireNonNulls = false)
        open class Page<T>(val items: List<T>)

        @JsonSchema(generateResource = false, requireNonNulls = false)
        class ChildPage : Page<Child>(emptyList())

        @JsonSchema(requireNonNulls = false, generateResource = false)
        class Tree<T>(val child: Tree<List<T>>, val children: List<Tree<List<T>>>)

        @JsonSchema
        class Flag(val isActive: Boolean) {
            val isReady: Boolean get() = isActive
        }

        typealias Label = String
        typealias Labels = List<Label>
        class Names : ArrayList<String>()
        class Lookup : HashMap<String, Int>()

        @JsonSchema(requireNonNulls = false)
        class Adapted(
            val _id: Label,
            val labels: Labels,
            val names: Names,
            val lookup: Lookup,
            val bytes: List<Byte>,
            @get:JvmName("getTitle") val original: String,
            @get:OneOf(String::class, Int::class) val code: Any,
        ) {
            val String.doubled: String get() = this + this
        }

        @JsonSchema(requireNonNulls = false)
        class RecursiveRoot(@get:OpenApiNullable val tree: RecursiveNode)
        class RecursiveNode(val children: List<RecursiveNode>)

        @JsonSchema
        class OptionalRole(
            @get:OpenApiNullable
            val role: Role?,
        )

        @JsonSchema(requireNonNulls = false)
        class FixedPage(val page: Fixed<String>)

        @JsonSchema(generateResource = false, requireNonNulls = false)
        class Fixed<T>(
            val value: T,
            @get:OpenApiNullable
            val next: Fixed<List<String>>?,
        )

        @JsonSchema
        @OneOf(
            Circle::class,
            discriminator = Discriminator(
                property = DiscriminatorProperty(name = "kind", type = String::class, injectInMappings = true),
                mapping = [MappedClass(value = Circle::class, name = "circle")],
            ),
        )
        interface Shape

        class Circle(val radius: Int) : Shape

        @OpenApiName("v1.Alias")
        class Alias(val number: Int)

        @CustomAnnotation
        annotation class Types(val primitive: KClass<*>, val array: KClass<*>, val alias: KClass<*>)

        @JsonSchema
        @Types(Int::class, Array<String>::class, Alias::class)
        class ClassLiterals

        @JsonSchema(requireNonNulls = false)
        class OptionalValues(
            val direct: Optional<String>,
            val listed: List<Optional<String>>,
            val mapped: Map<String, Optional<String>>,
            val nested: Map<String, List<Optional<String>>>,
            val objects: List<Optional<Child>>,
            val mappedObjects: Map<String, Optional<Child>>,
            @get:OpenApiDescription("Container description")
            val described: Map<String, Optional<String>>,
        )

        @OpenApi(
            path = "/users/{id}",
            pathParams = [OpenApiParam(name = "id", type = Int::class, allowEmptyValue = true)],
            queryParams = [OpenApiParam(name = "callbackUrl", allowEmptyValue = true)],
            responses = [OpenApiResponse(
                status = "200",
                content = [OpenApiContent(Properties::class)],
                headers = [OpenApiParam(name = "X-Result", type = Int::class, description = "Result count")],
            )],
            callbacks = [OpenApiCallback(
                name = "event",
                url = "{${'$'}{'$'}request.query.callbackUrl}",
                method = HttpMethod.POST,
                requestBody = OpenApiRequestBody(content = []),
                responses = [OpenApiResponse(
                    status = "200",
                    content = [OpenApiContent(Properties::class)],
                    headers = [OpenApiParam(
                        name = "X-Result",
                        type = Int::class,
                        description = "Result count",
                        allowEmptyValue = true,
                    )],
                )],
            )],
        )
        @OpenApi(
            path = "/optionals",
            responses = [OpenApiResponse(status = "200", content = [OpenApiContent(OptionalValues::class)])],
        )
        @OpenApi(
            path = "/containers",
            responses = [OpenApiResponse(status = "200", content = [OpenApiContent(Containers::class)])],
        )
        @OpenApi(
            path = "/alias",
            responses = [OpenApiResponse(status = "200", content = [OpenApiContent(Alias::class)])],
        )
        @OpenApi(
            path = "/upload",
            methods = [HttpMethod.POST],
            requestBody = OpenApiRequestBody(content = [OpenApiContent(java.io.InputStream::class)]),
        )
        @OpenApi(
            path = "/statuses",
            responses = [OpenApiResponse("203"), OpenApiResponse("418"), OpenApiResponse("451"), OpenApiResponse("500")],
        )
        @OpenApi(
            path = "/boxed",
            methods = [HttpMethod.POST],
            requestBody = OpenApiRequestBody(content = [OpenApiContent(Array<Byte>::class)]),
        )
        class Endpoint

        @JsonSchema
        enum class Role {
            @OpenApiName("administrator")
            @OpenApiDescription("Administrator")
            ADMIN,
            USER,
        }

        @JsonSchema(requireNonNulls = false)
        class FunctionGetters : Parent() {
            fun getName(): String =
                ""

            @OpenApiName("age")
            fun ageValue(): Int =
                1

            @OpenApiIgnore
            fun getIgnored(): String =
                ""

            fun issue(): String =
                ""

            fun getNeedsArgument(argument: String): String =
                argument

            fun getNothing() {}

            @OpenApiNullable
            fun getUnit(): Unit? =
                null

            suspend fun getSuspended(): String =
                ""

            private fun getPrivate(): String =
                ""

            @JvmName("getAlias")
            fun readAlias(): String =
                ""

            @JvmName("readRenamed")
            fun getRenamed(): String =
                ""
        }

        open class Parent {
            fun getInherited(): Boolean =
                true

            private fun getHidden(): String =
                ""
        }

        @JsonSchema(requireNonNulls = false)
        object StaticGetters {
            @JvmStatic
            fun getIgnored(): String =
                ""

            fun getName(): String =
                ""
        }

        class CompanionOwner {
            @JsonSchema(requireNonNulls = false)
            companion object {
                @JvmStatic
                fun getName(): String =
                    ""
            }
        }

        @JsonSchema(requireNonNulls = false)
        class RecursiveBranches(val first: Node, val second: Node)

        class Node(
            @get:OpenApiNullable
            val next: Node?,
        )
    """.trimIndent())

    private val record = SourceFile.java("AnnotatedRecord.java", """
        package parity;

        import io.javalin.openapi.*;

        @JsonSchema
        public record AnnotatedRecord(
            boolean isActive,
            String getToken,
            @OpenApiIgnore
            String secret,
            @OpenApiName("display_name")
            @OpenApiRequired
            String name
        ) {
            @OpenApiPropertyType(definedBy = String.class)
            public int getCode() { return 1; }
            public String getLabel() { return ""; }
            public String getName() { return name; }
            public String getSecret() { return secret; }
        }
    """.trimIndent())

    private lateinit var ap: CompiledSources
    private lateinit var ksp: CompiledSources

    @BeforeAll
    fun compileModels() {
        this.ap = compile(useKsp = false)
        this.ksp = compile(useKsp = true)
    }

    private class CompiledSources(val resources: File, val classLoader: ClassLoader)

    private fun compile(useKsp: Boolean): CompiledSources {
        val compilation = KotlinCompilation().apply {
            sources = listOf(source, record)
            inheritClassPath = true
            jvmTarget = "17"
            when {
                useKsp -> {
                    useKsp2()
                    symbolProcessorProviders = mutableListOf(OpenApiSymbolProcessorProvider())
                }
                else -> annotationProcessors = listOf(OpenApiAnnotationProcessor())
            }
        }
        val result = compilation.compile()
        check(result.exitCode == KotlinCompilation.ExitCode.OK) { result.messages }
        val resources = when {
            useKsp -> compilation.kspSourcesDir.resolve("resources")
            else -> result.outputDirectory
        }
        return CompiledSources(resources = resources, classLoader = result.classLoader)
    }

    private fun schema(name: String): JsonNode {
        val resource = "json-schemes/parity.$name"
        val apSchema = jsonMapper.readTree(ap.resources.resolve(resource))
        val kspSchema = jsonMapper.readTree(ksp.resources.resolve(resource))
        assertThat(kspSchema).describedAs("KSP schema for %s", name).isEqualTo(apSchema)
        assertThat(runtimeSchema(name)).describedAs("Reflection schema for %s", name).isEqualTo(apSchema)
        return apSchema
    }

    private fun runtimeSchema(name: String): JsonNode {
        val context = ReflectionSchemaContext()
        return jsonMapper.readTree(
            context.typeSchemaGenerator.createTypeSchema(
                type = context.introspect(ap.classLoader.loadClass("parity.${name.replace('.', '$')}")),
                inlineRefs = true,
            ).toJsonSchemaString()
        )
    }

    @Test
    fun `compilers publish matching document indexes and component identities`() {
        for (compiler in listOf(ap, ksp)) {
            assertThat(compiler.resources.resolve("openapi-plugin/.index").readLines()).containsExactly("openapi-default.json")
            val schemas = compiler.resources.resolve("json-schemes/index").readLines()
            assertThat(schemas).contains("parity.Properties", "parity.Containers").doesNotContain("parity.Page")
            schemas.forEach { assertThat(compiler.resources.resolve("json-schemes/$it")).isFile() }
        }

        val generated = jsonMapper.readTree(ap.resources.resolve("openapi-plugin/.metadata"))
        val symbols = jsonMapper.readTree(ksp.resources.resolve("openapi-plugin/.metadata"))
        assertThat(generated.path("components")).isEqualTo(symbols.path("components"))
        assertThat(generated.at("/components/default/v1.Alias").asText()).isEqualTo("parity.Alias")
        assertThat(generated.path("operations").toList()).containsExactlyInAnyOrderElementsOf(symbols.path("operations").toList())
    }

    @Test
    fun `nested custom annotation values retain their JSON types across backends`() {
        val schema = schema("CustomValues")
        val expected = jsonMapper.readTree(
            // language=json
            """
            {
              "enabled": true, "byteValue": 1, "shortValue": 2, "intValue": 3, "longValue": 4,
              "floatValue": 1.5, "doubleValue": 2.5, "letter": "x", "text": "label",
              "type": "parity.Child", "numbers": [1, 2]
            }
            """
        )
        assertThat(schema.path("nested")).isEqualTo(expected)
        assertThat(schema.path("entries")).containsExactly(expected)
    }

    private fun document(): JsonNode {
        val resource = "openapi-plugin/openapi-default.json"
        val apDocument = jsonMapper.readTree(ap.resources.resolve(resource))
        val kspDocument = jsonMapper.readTree(ksp.resources.resolve(resource))
        val context = ReflectionSchemaContext()
        val endpoint = context.introspect(ap.classLoader.loadClass("parity.Endpoint"))
        val routes = listOf(context.annotationsOf(endpoint))
        val runtimeDocument = jsonMapper.readTree(
            OpenApiSchemaGenerator(context = context, title = "", version = "").generateSchema(routes)
        )

        assertThat(kspDocument).isEqualTo(apDocument)
        assertThat(runtimeDocument).isEqualTo(apDocument)
        return apDocument
    }

    @Test
    fun `default response descriptions match the previous Javalin lookup`() {
        val responses = document().path("paths").path("/statuses").at("/get/responses")
        assertThat(responses.at("/203/description").asText()).isEqualTo("Non Authoritative Information")
        assertThat(responses.at("/418/description").asText()).isEqualTo("I'm a Teapot")
        assertThat(responses.at("/451/description").asText()).isEqualTo("Unavailable for Legal Reason")
        assertThat(responses.at("/500/description").asText()).isEqualTo("Server Error")
    }

    @Test
    fun `boxed byte arrays retain binary content`() {
        val content = document().path("paths").path("/boxed").at("/post/requestBody/content")
        assertThat(content.path("application/octet-stream").at("/schema/format").asText()).isEqualTo("binary")
    }

    @Test
    fun `nullable standalone enums admit a JSON null value`() {
        val role = schema("OptionalRole").at("/properties/role")
        assertThat(role.path("type").map { it.asText() }).contains("null")
        assertThat(role.path("enum").last().isNull).isTrue()
    }

    @Test
    fun `a fixed deeper specialization is not expanding recursion`() {
        val next = schema("FixedPage").at("/properties/page/properties/next")
        assertThat(next.at("/anyOf/1/type").asText()).isEqualTo("null")
        assertThat(next.at("/anyOf/0/properties/value/items/type").asText()).isEqualTo("string")
    }

    @Test
    fun `standalone alternatives include injected discriminator properties`() {
        val circle = schema("Shape").path("oneOf").single()
        assertThat(circle.at("/properties/kind/type").asText()).isEqualTo("string")
        assertThat(circle.path("required").map { it.asText() }).containsExactlyInAnyOrder("radius", "kind")
    }

    @Test
    fun `input stream uploads default to binary content`() {
        val content = document().path("paths").path("/upload").at("/post/requestBody/content")
        assertThat(content.fieldNames().asSequence().toList()).containsExactly("application/octet-stream")
        assertThat(content.path("application/octet-stream").path("schema")).isEqualTo(jsonMapper.readTree(
            // language=json
            """{"type":"string","format":"binary"}"""
        ))
    }

    @Test
    fun `only query parameters allow empty values`() {
        val parameters = document().path("paths").path("/users/{id}").path("get").path("parameters")
        val path = parameters.single { it.path("in").asText() == "path" }
        val query = parameters.single { it.path("in").asText() == "query" }

        assertThat(path.has("allowEmptyValue")).isFalse()
        assertThat(query.path("allowEmptyValue").asBoolean()).isTrue()
    }

    @Test
    fun `callback responses retain the same headers and content as ordinary responses`() {
        val operation = document().path("paths").path("/users/{id}").path("get")
        val response = operation.path("responses").path("200")
        val callbackResponse =
            operation
                .path("callbacks")
                .path("event")
                .path($$"{$request.query.callbackUrl}")
                .path("post")
                .path("responses")
                .path("200")

        assertThat(callbackResponse.path("headers").path("X-Result")).isEqualTo(jsonMapper.readTree(
            // language=json
            """{"schema":{"type":"integer","format":"int32"},"description":"Result count"}"""
        ))
        assertThat(callbackResponse).isEqualTo(response)
    }

    @Test
    fun `nested optionals unwrap in standalone schemas across backends`() {
        val properties = schema("OptionalValues").path("properties")
        val nullableString = jsonMapper.readTree(
            // language=json
            """{"type":["string","null"]}"""
        )

        assertThat(properties.path("direct")).isEqualTo(nullableString)
        assertThat(properties.path("listed").path("items")).isEqualTo(nullableString)
        assertThat(properties.path("mapped").path("additionalProperties")).isEqualTo(nullableString)
        assertThat(properties.path("nested").path("additionalProperties").path("items")).isEqualTo(nullableString)
        assertThat(properties.path("described").path("description").asText()).isEqualTo("Container description")
        assertThat(properties.path("described").path("additionalProperties")).isEqualTo(nullableString)
        val nullableChild = jsonMapper.readTree(
            // language=json
            """{"type":["object","null"],"properties":{"id":{"type":"integer","format":"int32"}}}"""
        )
        assertThat(properties.path("objects").path("items")).isEqualTo(nullableChild)
        assertThat(properties.path("mappedObjects").path("additionalProperties")).isEqualTo(nullableChild)
    }

    @Test
    fun `nested optionals retain nullable component references across backends`() {
        val schemas = document().path("components").path("schemas")
        val properties = schemas.path("OptionalValues").path("properties")
        val nullableString = jsonMapper.readTree(
            // language=json
            """{"type":["string","null"]}"""
        )
        val nullableReference = jsonMapper.readTree(
            // language=json
            $$"""{"anyOf":[{"$ref":"#/components/schemas/Child"},{"type":"null"}]}"""
        )

        assertThat(properties.path("listed").path("items")).isEqualTo(nullableString)
        assertThat(properties.path("mapped").path("additionalProperties")).isEqualTo(nullableString)
        assertThat(properties.path("objects").path("items")).isEqualTo(nullableReference)
        assertThat(properties.path("mappedObjects").path("additionalProperties")).isEqualTo(nullableReference)
        assertThat(schemas.has("Optional")).isFalse()
    }

    @Test
    fun `route annotations and referenced components produce the same document`() {
        val apDocument = document()
        val operation = apDocument.path("paths").path("/users/{id}").path("get")
        assertThat(operation.path("parameters")[0].path("required").asBoolean()).isTrue()
        val responseSchema = operation.path("responses").path("200").path("content").path("application/json").path("schema")
        assertThat(responseSchema.path($$"$ref").asText())
            .isEqualTo("#/components/schemas/Properties")
        assertThat(apDocument.path("components").path("schemas").has("Child")).isTrue()
    }

    @Test
    fun `Java record annotations and extra getters agree between AP and reflection`() {
        val apSchema = jsonMapper.readTree(ap.resources.resolve("json-schemes/parity.AnnotatedRecord"))
        assertThat(runtimeSchema("AnnotatedRecord")).isEqualTo(apSchema)
        assertThat(apSchema.path("properties").fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("display_name", "label", "isActive", "getToken", "code")
        assertThat(apSchema.path("required").map { it.asText() }).containsExactlyInAnyOrder("isActive", "display_name")
    }

    @Test
    fun `Kotlin optionality and explicit null are independent`() {
        val expected = jsonMapper.readTree(
            // language=json
            """
            {
              "name": {"type":["string","null"]},
              "names": {"type":["array","null"],"items":{"type":"string"}},
              "lookup": {"type":["object","null"],"additionalProperties":{"type":"integer","format":"int32"}},
              "strict": {"type":"string"},
              "forced": {"type":"string"},
              "present": {"type":"string"}
            }
            """
        )
        for (compiler in listOf(ap, ksp)) {
            val schema = jsonMapper.readTree(compiler.resources.resolve("json-schemes/parity.NullableValues"))
            assertThat(schema.path("properties")).isEqualTo(expected)
            assertThat(schema.path("required").map { it.asText() }).containsExactlyInAnyOrder("present", "forced")
        }
    }

    @Test
    fun `only scalar primitive redirects imply required`() {
        for (compiler in listOf(ap, ksp)) {
            val schema = jsonMapper.readTree(compiler.resources.resolve("json-schemes/parity.Redirects"))
            assertThat(schema.path("required").map { it.asText() }).containsExactly("id")
        }
        assertThat(runtimeSchema("Redirects").path("required").map { it.asText() }).containsExactly("id")
    }

    @Test
    fun `nested arrays and collections keep every container`() {
        val properties = schema("Containers").path("properties")
        val matrix = jsonMapper.readTree(
            // language=json
            """{"type":"array","items":{"type":"array","items":{"type":"string"}}}"""
        )
        assertThat(properties.path("matrix")).isEqualTo(matrix)
        assertThat(properties.path("nested")).isEqualTo(matrix)
        assertThat(properties.path("entries")).isEqualTo(jsonMapper.readTree(
            // language=json
            """{"type":"array","items":{"type":"object","additionalProperties":{"type":"integer","format":"int32"}}}"""
        ))
    }

    @Test
    fun `generic members use the arguments of their containing type`() {
        val properties = schema("Containers").path("properties")
        assertThat(properties.at("/children/properties/items/items/properties/id/type").asText()).isEqualTo("integer")
        assertThat(properties.at("/labels/properties/items/items/type").asText()).isEqualTo("string")
        val nested = properties.at("/pages/properties/items/items")
        assertThat(nested.at("/properties/items/items/properties/id/type").asText()).isEqualTo("integer")
        assertThat(properties.path("inherited")).isEqualTo(properties.path("children"))
    }

    @Test
    fun `expanding generic components refer back to the current specialization`() {
        val doc = document()
        val path = doc.at("/components/schemas/Containers/properties/tree").path($$"$ref").asText()
        assertThat(path).startsWith("#/components/schemas/Tree")
        val child = doc.at(path.removePrefix("#")).at("/properties/child")
        assertThat(child.path($$"$ref").asText()).isEqualTo(path)
        assertThat(doc.at(path.removePrefix("#")).at("/properties/children/items").path($$"$ref").asText()).isEqualTo(path)
    }

    @Test
    fun `different page arguments resolve to different components`() {
        val doc = document()
        val properties = doc.at("/components/schemas/Containers/properties")
        fun pageItem(name: String): JsonNode {
            val reference = properties.path(name).path($$"$ref").asText()
            return doc.at(reference.removePrefix("#")).at("/properties/items/items")
        }

        assertThat(pageItem("children").path($$"$ref").asText()).isEqualTo("#/components/schemas/Child")
        assertThat(pageItem("labels").path("type").asText()).isEqualTo("string")
    }

    @Test
    fun `aliases inherited containers and getter names match the wire shape`() {
        val properties = schema("Adapted").path("properties")
        assertThat(properties.at("/_id/type").asText()).isEqualTo("string")
        assertThat(properties.at("/labels/items/type").asText()).isEqualTo("string")
        assertThat(properties.path("names")).isEqualTo(properties.path("labels"))
        assertThat(properties.at("/lookup/additionalProperties/type").asText()).isEqualTo("integer")
        assertThat(properties.at("/bytes/type").asText()).isEqualTo("array")
        assertThat(properties.has("title")).isTrue()
        assertThat(properties.has("doubled")).isFalse()
        assertThat(properties.at("/code/oneOf").map { it.path("type").asText() }).containsExactly("string", "integer")
    }

    @Test
    fun `nullable recursive uses do not widen the anchored type`() {
        val node = schema("RecursiveRoot").at("/properties/tree/anyOf/0")
        assertThat(node.path("type").asText()).isEqualTo("object")
        assertThat(node.path($$"$anchor").asText()).isNotBlank()
        assertThat(node.at("/properties/children/items").path($$"$ref").asText()).isEqualTo("#" + node.path($$"$anchor").asText())
    }

    @Test
    fun `Kotlin boolean properties use the Jackson Kotlin wire name`() {
        val flag = ap.classLoader.loadClass("parity.Flag").getDeclaredConstructor(Boolean::class.java).newInstance(true)
        val serialized = jacksonObjectMapper().valueToTree<JsonNode>(flag)
        assertThat(serialized.fieldNames().asSequence().toList()).containsExactlyInAnyOrder("isActive", "isReady")
        assertThat(schema("Flag").path("properties").fieldNames().asSequence().toList()).containsExactlyInAnyOrder("isActive", "isReady")
    }

    @Test
    fun `custom annotations retain primitive array and renamed class literals`() {
        val literals = schema("ClassLiterals")
        assertThat(literals.path("primitive").asText()).isEqualTo("int")
        assertThat(literals.path("array").asText()).isEqualTo("java.lang.String[]")
        assertThat(literals.path("alias").asText()).isEqualTo("parity.v1.Alias")
    }

    @Test
    fun `dotted component names are preserved in keys and references`() {
        val doc = document()
        assertThat(doc.at("/components/schemas/v1.Alias/properties/number/type").asText()).isEqualTo("integer")
        val schema = doc.path("paths").path("/alias").at("/get/responses/200/content/application~1json/schema")
        assertThat(schema.path($$"$ref").asText()).isEqualTo("#/components/schemas/v1.Alias")
    }

    @Test
    fun `properties annotations and nested types produce the same schema`() {
        val schema = schema("Properties")
        val expected = jsonMapper.readTree(
            // language=json
            """
            {
              "display_name": {"type": "string"},
              "label": {"type": ["string", "null"]},
              "values": {"type": "array", "items": {"type": "integer", "format": "int32"}},
              "mapping": {"type": "object", "additionalProperties": {"type": "integer", "format": "int32"}},
              "child": {"type": "object", "properties": {"id": {"type": "integer", "format": "int32"}}}
            }
            """
        )
        assertThat(schema.path("properties")).isEqualTo(expected)
        assertThat(schema.path("required").map { it.asText() }).containsExactly("display_name")
    }

    @Test
    fun `enum names and descriptions produce the same schema`() {
        val schema = schema("Role")
        assertThat(schema.path("enum").map { it.asText() }).containsExactly("administrator", "USER")
        assertThat(schema.path("x-enum-descriptions").map { it.asText() }).containsExactly("Administrator", "")
    }

    @Test
    fun `explicit getters produce the same schema`() {
        val properties = schema("FunctionGetters").path("properties")
        assertThat(properties.fieldNames().asSequence().toList()).containsExactlyInAnyOrder("name", "age", "inherited", "private", "alias", "unit")
        assertThat(properties.path("name").path("type").asText()).isEqualTo("string")
        assertThat(properties.path("age").path("type").asText()).isEqualTo("integer")
        assertThat(properties.path("inherited").path("type").asText()).isEqualTo("boolean")
    }

    @Test
    fun `static getters are excluded by every backend`() {
        val properties = schema("StaticGetters").path("properties")
        assertThat(properties.fieldNames().asSequence().toList()).containsExactly("name")
    }

    @Test
    fun `companion getters retain their instance methods`() {
        val properties = schema("CompanionOwner.Companion").path("properties")
        assertThat(properties.fieldNames().asSequence().toList()).containsExactly("name")
    }

    @Test
    fun `recursive branches have unique reference targets`() {
        val schema = schema("RecursiveBranches")
        val anchors = schema.findValuesAsText("\$anchor")
        val references = schema.findValuesAsText("\$ref")
        assertThat(anchors).hasSize(2).doesNotHaveDuplicates()
        assertThat(references).containsExactlyInAnyOrderElementsOf(anchors.map { "#$it" })
    }
}
