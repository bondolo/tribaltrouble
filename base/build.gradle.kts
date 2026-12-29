plugins {
    `java-library`
}

dependencies {
    api(project(":common"))
    annotationProcessor(platform(libs.micronaut.platform))
    annotationProcessor(libs.micronaut.inject.java)
    annotationProcessor(libs.micronaut.serde.processor)
    compileOnlyApi(libs.jspecify)
    testRuntimeOnly(project(":assets")) {
        capabilities { requireCapability("com.oddlabs.tribaltrouble:assets-data") }
    }
}

val buildVersion = project.version.toString()
val gitExec = providers.exec {
    commandLine("git", "rev-parse", "--short", "HEAD")
    isIgnoreExitValue = true
}
val gitCommit = gitExec.result.zip(gitExec.standardOutput.asText) { res, out ->
    if (res.exitValue == 0) out.trim() else ""
}.orElse("")

val generateBuildInfo = tasks.register("generateBuildInfo") {
    val outputDir = layout.buildDirectory.dir("generated/resources/buildInfo")
    inputs.property("version", buildVersion)
    inputs.property("commit", gitCommit)
    outputs.dir(outputDir)
    doLast {
        val propsFile = outputDir.get().file("com/oddlabs/tt/base/global/build-info.properties").asFile
        propsFile.parentFile.mkdirs()
        propsFile.writeText(
            "version=$buildVersion\ncommit=${gitCommit.get()}\n",
            Charsets.UTF_8
        )
    }
}

sourceSets.main {
    resources.srcDir(generateBuildInfo)
}
