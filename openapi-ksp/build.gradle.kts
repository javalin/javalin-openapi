description = "Javalin OpenAPI KSP | Kotlin Symbol Processing backend for OpenAPI schema generation (experimental)"

dependencies {
    api(project(":openapi-generator"))
    api(project(":introspection:introspection-ksp"))

    testImplementation(libs.kctfork.core)
    testImplementation(libs.kctfork.ksp)
    testRuntimeOnly(libs.ksp.symbol.processing.aa.embeddable)
    testImplementation(libs.junit.jupiter.api)
    testImplementation(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.assertj.core)
    testImplementation(gradleTestKit())
}

tasks.test {
    val processor = sourceSets.main.get().runtimeClasspath
    inputs.files(processor)
    systemProperty("kotlinVersion", libs.versions.kotlin.get())
    systemProperty("kspVersion", libs.versions.ksp.get())
    systemProperty("gradleHome", gradle.gradleUserHomeDir)
    doFirst {
        systemProperty("processorClasspath", processor.asPath)
    }
}
