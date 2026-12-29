import com.smushytaco.lwjgl_gradle.Module

plugins {
    `java-library`
    alias(libs.plugins.lwjgl3)
}

lwjgl {
    // Strongly recommended: set LWJGL version explicitly
    version = libs.versions.lwjgl.get()

    // Add LWJGL modules + the correct native artifacts
    implementation(
        Module.CORE,
        Module.OPENGL,
        Module.STB)
}

dependencies {
    api(project(":common"))
}

val authoring = sourceSets.create("authoring") {
    compileClasspath += sourceSets["main"].output + configurations["compileClasspath"]
    runtimeClasspath += output + compileClasspath + configurations["runtimeClasspath"]
}

sourceSets["test"].compileClasspath += authoring.output
sourceSets["test"].runtimeClasspath += authoring.output

tasks.named("check") {
    dependsOn(tasks.named("authoringClasses"))
}
