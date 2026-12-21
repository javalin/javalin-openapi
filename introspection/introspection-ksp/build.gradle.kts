description = "Introspection KSP | Kotlin Symbol Processing TypeIntrospector backend"

dependencies {
    api(project(":introspection:introspection-api"))
    implementation(libs.ksp.symbol.processing.api)
}
