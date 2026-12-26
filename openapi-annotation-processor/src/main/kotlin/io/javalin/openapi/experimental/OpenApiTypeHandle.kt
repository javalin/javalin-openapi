package io.javalin.openapi.experimental

import io.javalin.introspection.InternalIntrospectionApi
import javax.lang.model.element.Element
import javax.lang.model.type.ArrayType
import javax.lang.model.type.DeclaredType
import javax.lang.model.type.TypeMirror

@OptIn(InternalIntrospectionApi::class)
val OpenApiType.mirror: TypeMirror
    get() = requireNotNull(definition).source as TypeMirror

val OpenApiType.source: Element
    get() {
        var type = this
        while (type.mirror is ArrayType) {
            type = type.generics.single()
        }
        return (type.mirror as DeclaredType).asElement()
    }
