plugins { java; id("com.gradleup.shadow") }
repositories {
    exclusiveContent {
        forRepository { maven("https://jitpack.io") }
        filter { includeModule("com.github.MilkBowl","VaultAPI") }
    }
    exclusiveContent {
        forRepository { maven("https://repo.extendedclip.com/content/repositories/placeholderapi/") }
        filter { includeGroup("me.clip") }
    }
}
dependencies {
    val vaultApi = "com.github.MilkBowl:VaultAPI:1.7.1"
    compileOnly(vaultApi) { isTransitive = false }
    testImplementation(vaultApi) { isTransitive = false }
    compileOnly("me.clip:placeholderapi:2.12.3") { isTransitive = false }
    implementation(project(":rive-storage"))
    testImplementation("com.google.code.gson:gson:2.15.0")
    implementation("redis.clients:jedis:5.2.0") {
        // Paper supplies Gson. Avoid embedding an older second copy from Jedis.
        exclude(group = "com.google.code.gson", module = "gson")
    }
    val paperApi = "io.papermc.paper:paper-api:26.4.1.build.93-beta"
    compileOnly(paperApi)
    testImplementation(paperApi)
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

// A separate consumer with only public APIs and Paper on its compilation classpath.
val serviceCheck = sourceSets.create("serviceCheck")
dependencies {
    add(serviceCheck.compileOnlyConfigurationName,project(":rive-api"))
    add(serviceCheck.compileOnlyConfigurationName,"me.clip:placeholderapi:2.12.3") {isTransitive=false}
    add(serviceCheck.compileOnlyConfigurationName,"io.papermc.paper:paper-api:26.4.1.build.93-beta")
}
tasks.register<Jar>("serviceCheckJar") {
    group = "verification"
    from(serviceCheck.output)
    destinationDirectory = layout.buildDirectory.dir("fixtures")
    archiveFileName = "RiveServiceCheck.jar"
}
tasks.check { dependsOn(serviceCheck.classesTaskName) }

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
