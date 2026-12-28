plugins { java; id("com.gradleup.shadow") }
repositories {
    exclusiveContent {
        forRepository { maven("https://repo.extendedclip.com/content/repositories/placeholderapi/") }
        filter { includeGroup("me.clip") }
    }
}
dependencies {
    compileOnly("me.clip:placeholderapi:2.12.3") { isTransitive = false }
    implementation(project(":rive-storage"))
    testImplementation("com.google.code.gson:gson:2.15.0")
    implementation("redis.clients:jedis:5.2.0")
    compileOnly("io.papermc.paper:paper-api:26.4.1.build.93-beta")
}
tasks.processResources { filesMatching("plugin.yml") { expand("version" to project.version) } }
tasks.jar { archiveClassifier = "thin" }
tasks.shadowJar {
    archiveFileName = "RiveCore.jar"
    filesMatching("META-INF/services/**") { duplicatesStrategy = DuplicatesStrategy.INCLUDE }
    mergeServiceFiles()
    exclude("META-INF/*.RSA", "META-INF/*.SF", "META-INF/*.DSA", "org/slf4j/**")
    relocate("com.zaxxer.hikari", "dev.rive.internal.hikari")
}
tasks.assemble { dependsOn(tasks.shadowJar) }

tasks.test { exclude("**/RedisIT.class") }
tasks.register<Test>("redisTest") {
    group = "verification"
    description = "Checks authenticated Redis pub/sub on the isolated Compose port."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    include("**/RedisIT.class")
    outputs.upToDateWhen { false }
    outputs.doNotCacheIf("Depends on external Redis state") { true }
}
