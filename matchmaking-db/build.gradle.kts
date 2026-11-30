plugins {
    `java-library`
}

dependencies {
    implementation(libs.flyway.core)
    compileOnlyApi(libs.jspecify)
    testImplementation(libs.sqlite)
}

tasks.named<JavaCompile>("compileJava") {
    options.compilerArgs.addAll(listOf("--add-reads", "com.oddlabs.matchdb=ALL-UNNAMED"))
}
