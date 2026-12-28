plugins { application }
application { mainClass.set("dev.rive.web.Web") }
dependencies {
    implementation(project(":rive-storage"))
    implementation(platform("org.springframework.boot:spring-boot-dependencies:4.2.1"))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    testImplementation("org.springframework:spring-test")
}
val npm = if (System.getProperty("os.name").startsWith("Windows")) "npm.cmd" else "npm"
val dependenciesUi by tasks.registering(Exec::class) {
    workingDir("ui")
    inputs.files("ui/package.json", "ui/package-lock.json")
    outputs.dir("ui/node_modules")
    commandLine(npm, "ci", "--no-fund", "--no-audit", "--ignore-scripts")
}
val frontend by tasks.registering(Exec::class) {
    dependsOn(dependenciesUi)
    workingDir("ui")
    inputs.files(fileTree("ui/src"), "ui/package.json", "ui/package-lock.json", "ui/tsconfig.json")
    outputs.dir(layout.buildDirectory.dir("frontend"))
    commandLine(npm, "run", "build")
}
tasks.processResources { from(frontend) { into("static") } }
