plugins {
    `java-library`
}

dependencies {
    api(project(":simulation"))
    implementation(project(":base"))
    implementation(project(":common"))
    compileOnlyApi(libs.jspecify)

    testImplementation(testFixtures(project(":simulation")))
    testRuntimeOnly(project(":assets")) {
        capabilities { requireCapability("com.oddlabs.tribaltrouble:assets-data") }
    }
}
