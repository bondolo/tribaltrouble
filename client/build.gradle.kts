import com.smushytaco.lwjgl_gradle.Module

plugins {
    `java-library`
    alias(libs.plugins.lwjgl3)
}

lwjgl {
    version = libs.versions.lwjgl.get()
    implementation(
        Module.CORE,
        Module.OPENGL
    )
}

dependencies {
    api(project(":base"))
    api(project(":common"))
    api(project(":simulation"))
    api(project(":ai"))
    api(project(":procedural"))
    api(project(":net"))
    api(project(":window"))
    api(project(":audio"))
    api(project(":engine"))
    api(project(":scenery"))
    implementation(project(":effects"))
    api(project(":gui"))
    compileOnlyApi(libs.jspecify)
    testImplementation(testFixtures(project(":engine")))
    testImplementation(testFixtures(project(":simulation")))
    testRuntimeOnly(project(":assets"))
}
