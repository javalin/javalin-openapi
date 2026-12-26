# Schema Generation

The annotation processor automatically generates OpenAPI component schemas from your Java/Kotlin classes. This page covers type mappings and property-level annotations that control schema output.

## Type Mappings

### Primitive & Common Types

| Java Type | OpenAPI Type | Format |
|-----------|-------------|--------|
| `boolean` / `Boolean` | `boolean` | - |
| `byte` / `Byte` | `integer` | `int32` |
| `short` / `Short` | `integer` | `int32` |
| `int` / `Integer` | `integer` | `int32` |
| `long` / `Long` | `integer` | `int64` |
| `float` / `Float` | `number` | `float` |
| `double` / `Double` | `number` | `double` |
| `char` / `Character` | `string` | - |
| `String` | `string` | - |
| `BigDecimal` | `string` | - |
| `BigInteger` | `integer` | - |
| `UUID` | `string` | `uuid` |

### Date & Time Types

| Java Type | OpenAPI Type | Format |
|-----------|-------------|--------|
| `java.util.Date` | `string` | `date` |
| `LocalDate` | `string` | `date` |
| `LocalDateTime` | `string` | `date-time` |
| `ZonedDateTime` | `string` | `date-time` |
| `OffsetDateTime` | `string` | `date-time` |
| `Instant` | `string` | `date-time` |
| `LocalTime` | `string` | `time` |
| `Duration` | `string` | `duration` |

### URI Types

| Java Type | OpenAPI Type | Format |
|-----------|-------------|--------|
| `URI` | `string` | `uri` |
| `URL` | `string` | `uri` |

### Binary Types

| Java Type | OpenAPI Type | Format |
|-----------|-------------|--------|
| `byte[]` | `string` | `binary` |
| `InputStream` | `string` | `binary` |
| `File` | `string` | `binary` |

### Collections & Maps

| Java Type | OpenAPI Representation |
|-----------|----------------------|
| `List<T>` / `T[]` | `{ "type": "array", "items": { ... } }` |
| `Map<K, V>` | `{ "type": "object", "additionalProperties": { ... } }` |
| `Object` | `{ "type": "object" }` |

### Optional

`java.util.Optional<T>` is automatically unwrapped to a nullable `T` schema. For example, `Optional<String>` produces `"type": ["string", "null"]`.

## Property Resolution

By default, properties are resolved from getter methods following JavaBean conventions. For Java getters:

- `getName()` -> `name`
- `isActive()` -> `active`

A Kotlin Boolean property named `isActive` keeps its name. With Kapt, give value class properties an explicit JVM getter name, for example `@get:JvmName("getId") val id: UserId`.

### Java Records

Record components are used directly as properties.

With KSP, annotate any hand-written record accessor directly. If a Java record declares its own canonical or compact constructor, compile it separately or use APT/Kapt.

### Field-based Resolution

Use `@OpenApiByFields` to include fields alongside getters:

```kotlin
@OpenApiByFields(value = Visibility.PUBLIC)
class Config {
    val host: String = ""
    val port: Int = 0
}
```

The `value` parameter controls the minimum field visibility. Use `only = true` to ignore methods entirely.

Use APT/Kapt for `@OpenApiByFields(only = true)` or `@OpenApiByFields(Visibility.PRIVATE)`. KSP rejects both settings.

## Property Annotations

### @OpenApiIgnore

Exclude a property from the schema:

```kotlin
@OpenApiIgnore
fun getInternalId(): String = ...
```

### @OpenApiRequired

Force a property to appear in the `required` array:

```kotlin
@get:OpenApiRequired
val name: String = ""
```

### @OpenApiName

Override the property name in the schema:

```kotlin
@get:OpenApiName("user_name")
val name: String = ""
```

### @OpenApiDescription

Add a description to a property or class:

```kotlin
@get:OpenApiDescription("The user's display name")
val name: String = ""
```

### @OpenApiPropertyType

Override the schema type for a property:

```kotlin
@get:OpenApiPropertyType(definedBy = String::class)
val id: ObjectId = ObjectId()
```

### @OpenApiNullable

Mark a property as nullable. In OAS 3.1.0, nullable types use a type array instead of `"nullable": true`:

```kotlin
@get:OpenApiNullable
val middleName: String? = null
```

For simple types, this produces `"type": ["string", "null"]`. For `$ref` types, nullable is expressed using `anyOf`:

```json
{
  "field": {
    "anyOf": [
      { "$ref": "#/components/schemas/SomeType" },
      { "type": "null" }
    ]
  }
}
```

## Recursive Types

Self-referencing types are handled via `$ref`:

```kotlin
class TreeNode {
    val value: String = ""
    val left: TreeNode? = null
    val right: TreeNode? = null
}
```

The `left` and `right` properties reference `#/components/schemas/TreeNode`.

## Generic Types

Generic type parameters are resolved when used in concrete contexts. `Page<User>` resolves `items` as an array of `User`.

## Custom Type Mappings

Register custom type mappings in the [scripting configuration](../advanced/scripting):

```groovy
configuration.simpleTypeMappings['org.bson.types.ObjectId'] = new SimpleType("string")
```
