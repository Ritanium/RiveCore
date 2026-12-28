plugins { java; id("com.gradleup.shadow") }
dependencies {
    implementation(project(":rive-common"))
    compileOnly("com.velocitypowered:velocity-api:4.4.1")
    annotationProcessor("com.velocitypowered:velocity-api:4.4.1")
}
