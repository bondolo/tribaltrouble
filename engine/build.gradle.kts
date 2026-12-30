import com.smushytaco.lwjgl_gradle.Module

plugins {
    `java-library`
    `java-test-fixtures`
    alias(libs.plugins.lwjgl3)
}

lwjgl {
    version = libs.versions.lwjgl.get()
    implementation(
        Module.CORE,
        Module.OPENGL,
        Module.SDL,
        Module.STB
    )
}

dependencies {
    api(project(":base"))
    api(project(":common"))
    api(project(":simulation"))
    implementation(project(":procedural"))
    api(project(":window"))
    api(libs.joml)
    compileOnlyApi(libs.jspecify)
    testFixturesCompileOnly(libs.jspecify)
}

configurations.testFixturesImplementation.configure {
    extendsFrom(configurations.implementation.get())
}
