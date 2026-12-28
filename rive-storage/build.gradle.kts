plugins { `java-library` }
dependencies {
    api(project(":rive-common"))
    // Paper provides this exact library. Keep it out of the deployment JAR.
    compileOnly("com.google.code.gson:gson:2.15.0")
    testImplementation("com.google.code.gson:gson:2.15.0")
    compileOnly("org.yaml:snakeyaml:2.2")
    testImplementation("org.yaml:snakeyaml:2.2")
    implementation("com.zaxxer:HikariCP:7.1.0")
    runtimeOnly("org.xerial:sqlite-jdbc:3.55.0.0")
    runtimeOnly("org.postgresql:postgresql:42.7.15")
    runtimeOnly("com.mysql:mysql-connector-j:26.10.0")
    runtimeOnly("org.mariadb.jdbc:mariadb-java-client:4.0.0")
}

tasks.test { exclude("**/ProviderIT.class") }
tasks.register<Test>("providerTest") {
    group = "verification"
    description = "Runs migrations and cross-pool tests against an isolated loopback SQL database."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    include("**/ProviderIT.class")
    outputs.upToDateWhen { false }
    outputs.doNotCacheIf("Depends on external database state") { true }
}
