plugins {
    `java-library`
}

dependencies {
    api(project(":common"))
    annotationProcessor(platform(libs.micronaut.platform))
    annotationProcessor(libs.micronaut.inject.java)
    annotationProcessor(libs.micronaut.serde.processor)
    compileOnlyApi(libs.jspecify)
}
