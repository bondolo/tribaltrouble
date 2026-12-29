import net.ltgt.gradle.errorprone.errorprone

plugins {
    `java-gradle-plugin`
    alias(libs.plugins.errorprone)
    alias(libs.plugins.spotless)
}

java {
    sourceCompatibility = JavaVersion.VERSION_27
    targetCompatibility = JavaVersion.VERSION_27
}

spotless {
    java {
        googleJavaFormat(libs.versions.googleJavaFormat.get()).maxLineLength(120)
        formatAnnotations()
        trimTrailingWhitespace()
        endWithNewline()
    }
}

dependencies {
    compileOnly(libs.jspecify)
    "errorprone"(libs.errorprone.core)

    testImplementation(libs.jspecify)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

gradlePlugin {
    plugins {
        register("assetPipeline") {
            id = "com.oddlabs.asset-pipeline"
            implementationClass = "com.oddlabs.buildlogic.AssetPipelinePlugin"
        }
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.errorprone {
        // Gradle injects services onto decorated abstract task getters via @Inject.
        disable("JavaxInjectOnAbstractMethod")
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
