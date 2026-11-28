plugins {
    `java-library`
}

dependencies {
    api(platform(libs.micronaut.platform))
    annotationProcessor(platform(libs.micronaut.platform))
    annotationProcessor(libs.micronaut.inject.java)
    annotationProcessor(libs.micronaut.serde.processor)
    testAnnotationProcessor(platform(libs.micronaut.platform))
    testAnnotationProcessor(libs.micronaut.inject.java)
    testAnnotationProcessor(libs.micronaut.serde.processor)
    api(libs.micronaut.serde.api)
    api(libs.jackson.annotations)
    runtimeOnly(libs.micronaut.serde.jackson)
    runtimeOnly(libs.micronaut.serde.jackson.cbor)
    compileOnlyApi(libs.jspecify)
    api(libs.joml)
}

tasks.named<JavaCompile>("compileTestJava") {
    options.compilerArgs.addAll(listOf("--add-modules", "java.desktop"))
}

tasks.withType<Test>().configureEach {
    jvmArgs("--add-modules", "java.desktop")
}