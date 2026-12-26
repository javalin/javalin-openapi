description = "Introspection KSP | Kotlin Symbol Processing TypeIntrospector backend"

dependencies {
    api(project(":introspection:introspection-api"))
    api(libs.ksp.symbol.processing.api)
}
