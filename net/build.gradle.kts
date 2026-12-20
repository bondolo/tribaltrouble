plugins {
    `java-library`
}

dependencies {
    api(project(":simulation"))
    api(project(":ai"))
    implementation(project(":base"))
    implementation(project(":common"))
    annotationProcessor(platform(libs.micronaut.platform))
    annotationProcessor(libs.micronaut.inject.java)
    annotationProcessor(libs.micronaut.serde.processor)
    compileOnlyApi(libs.jspecify)

    testImplementation(testFixtures(project(":common")))
    testImplementation(testFixtures(project(":simulation")))
    testImplementation(project(":server"))
    testRuntimeOnly(project(":assets")) {
        capabilities { requireCapability("com.oddlabs.tribaltrouble:assets-data") }
    }
}
