plugins { java; id("com.gradleup.shadow") }
tasks.jar { archiveClassifier = "thin" }
tasks.shadowJar { archiveFileName = "RiveCore-Velocity.jar" }
tasks.assemble { dependsOn(tasks.shadowJar) }
dependencies {
    implementation(project(":rive-common"))
    compileOnly("com.velocitypowered:velocity-api:4.4.1")
    annotationProcessor("com.velocitypowered:velocity-api:4.4.1")
}
