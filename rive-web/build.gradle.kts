plugins { application }
application { mainClass.set("dev.rive.web.Web") }
dependencies {
    implementation(project(":rive-storage"))
    implementation(platform("org.springframework.boot:spring-boot-dependencies:4.2.1"))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    testImplementation("org.springframework:spring-test")
}
val npm = if (System.getProperty("os.name").startsWith("Windows")) "npm.cmd" else "npm"
val dependenciesUi = tasks.register<Exec>("dependenciesUi") {
    workingDir("ui")
    inputs.files("ui/package.json", "ui/package-lock.json")
    outputs.dir("ui/node_modules")
    commandLine(npm, "ci", "--no-fund", "--no-audit", "--ignore-scripts")
}
val frontend = tasks.register<Exec>("frontend") {
    dependsOn(dependenciesUi)
    workingDir("ui")
    inputs.files(fileTree("ui/src"), "ui/package.json", "ui/package-lock.json", "ui/tsconfig.json")
    outputs.dir(layout.buildDirectory.dir("frontend"))
    commandLine(npm, "run", "build")
}
tasks.processResources {
    from(frontend) { into("static") }
    for (name in listOf("react","react-dom","scheduler")) {
        from("ui/node_modules/$name/LICENSE") { into("META-INF/rivecore/$name") }
    }
}
distributions.main {
    contents {
        from(listOf(rootProject.file("LICENSE"), rootProject.file("THIRD_PARTY_NOTICES"), tasks.named("runtimeNotices"))) {
            into("notices")
        }
        from(rootProject.file("licenses")) { into("notices/licenses") }
    }
}
