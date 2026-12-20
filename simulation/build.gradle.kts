plugins {
    `java-library`
    `java-test-fixtures`
}

dependencies {
    api(project(":base"))
    api(project(":common"))
    annotationProcessor(platform(libs.micronaut.platform))
    annotationProcessor(libs.micronaut.inject.java)
    annotationProcessor(libs.micronaut.serde.processor)
    api(libs.joml)
    compileOnlyApi(libs.jspecify)
    testImplementation(testFixtures(project(":common")))
    testFixturesCompileOnly(libs.jspecify)

    testRuntimeOnly(project(":assets")) {
        capabilities { requireCapability("com.oddlabs.tribaltrouble:assets-data") }
    }
}
