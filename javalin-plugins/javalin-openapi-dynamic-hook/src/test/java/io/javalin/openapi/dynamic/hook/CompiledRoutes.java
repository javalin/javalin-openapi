package io.javalin.openapi.dynamic.hook;

import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiResponse;

@OpenApi(path = "/internal", ignore = true)
@OpenApi(
    path = "/account",
    versions = "v1",
    responses = @OpenApiResponse(status = "200", content = @OpenApiContent(from = User.class))
)
@OpenApi(
    path = "files/<path>",
    versions = "v2",
    pathParams = @OpenApiParam(name = "path"),
    responses = @OpenApiResponse(status = "204")
)
class CompiledRoutes {}
