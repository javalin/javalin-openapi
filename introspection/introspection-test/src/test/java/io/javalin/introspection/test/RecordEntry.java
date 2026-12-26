package io.javalin.introspection.test;

import io.javalin.openapi.OpenApiIgnore;
import io.javalin.openapi.OpenApiName;

public record RecordEntry<T>(@OpenApiName("key") long id, T value, @OpenApiIgnore String secret) {
    public String getSecret() {
        return secret;
    }
}
