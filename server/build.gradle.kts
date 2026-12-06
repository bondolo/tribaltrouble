plugins {
    `java-library`
}

dependencies {
    implementation(project(":common"))
    implementation(project(":base"))
    implementation(project(":matchmaking-db"))
    implementation(libs.sqlite)
}

tasks.named<JavaCompile>("compileJava") {
    options.compilerArgs.addAll(listOf("--add-reads", "com.oddlabs.server=ALL-UNNAMED"))
}

tasks.register<Jar>("router") {
    dependsOn("classes")
    archiveFileName.set("router.jar")
    from(project(":common").sourceSets["main"].output) {
        include("com/oddlabs/net/**/*class")
        include("com/oddlabs/util/**/*class")
        include("com/oddlabs/router/**/*class")
    }
    from(project(":matchmaking-db").sourceSets["main"].output) {
        include("com/oddlabs/matchdb/**/*class")
        include("db/migration/*.sql")
    }
    from(sourceSets["main"].output) {
        include("com/oddlabs/routerserver/**/*class")
        include("com/oddlabs/matchserver/DBUtils*.class")
    }
}

tasks.register<Jar>("matchmaker") {
    dependsOn("classes")
    archiveFileName.set("matchmaking.jar")
    from(project(":common").sourceSets["main"].output) {
        include("com/oddlabs/net/**/*class")
        include("com/oddlabs/util/**/*class")
        include("com/oddlabs/matchmaking/**/*class")
        include("com/oddlabs/registration/**/*class")
    }
    from(project(":matchmaking-db").sourceSets["main"].output) {
        include("com/oddlabs/matchdb/**/*class")
        include("db/migration/*.sql")
    }
    from(project(":base").sourceSets["main"].output) {
        include("com/oddlabs/tt/base/matchmaking/**/*class")
        include("com/oddlabs/tt/base/model/**/*class")
    }
    from(sourceSets["main"].output) {
        include("com/oddlabs/matchserver/**/*class")
    }
}

tasks.register("all") {
    dependsOn("router", "matchmaker")
}
