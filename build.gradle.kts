import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.HexFormat
import org.gradle.api.artifacts.component.ModuleComponentIdentifier

plugins {
    base
    id("com.gradleup.shadow") version "9.6.1" apply false
}

version = "0.1.0-dev"

subprojects {
    apply(plugin = "java-library")
    group = "dev.rive"
    version = rootProject.version
    repositories {
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/")
    }
    extensions.configure<JavaPluginExtension> {
        toolchain.languageVersion = JavaLanguageVersion.of(25)
    }
    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.compilerArgs.add("-Xlint:deprecation")
    }
    dependencies {
        "testImplementation"(platform("org.junit:junit-bom:5.14.5"))
        "testImplementation"("org.junit.jupiter:junit-jupiter")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }
    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        testLogging { events("failed", "skipped") }
    }
}

// Preserve dependency-specific notices before shaded JARs merge identically named resources.
abstract class RuntimeNotices : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val libraries: ConfigurableFileCollection
    @get:Input abstract val coordinates: MapProperty<String,String>
    @get:OutputFile abstract val output: RegularFileProperty

    @TaskAction fun collect() {
        val pattern = Regex("""(?i)^(?:licen[cs]e|copying|copyright|notice|third[-_]party)(?:[._-].*)?$""")
        val headings = StringBuilder("External runtime inputs before packaging\nSHA-256  Maven coordinate\n")
        val notices = StringBuilder()
        val resolved = coordinates.get()
        for (file in libraries.files.sortedBy { it.name }) {
            val id = resolved.getValue(file.name)
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    digest.update(buffer, 0, size)
                }
            }
            headings.append(HexFormat.of().formatHex(digest.digest())).append("  ").appendLine(id)
            ZipFile(file).use { jar ->
                val documents = jar.entries().asSequence().filter { entry ->
                    !entry.isDirectory && !entry.name.endsWith(".class") &&
                        pattern.matches(entry.name.substringAfterLast('/'))
                }.sortedBy { it.name }
                for (entry in documents) {
                    notices.appendLine("\n===== $id / ${entry.name} =====")
                    jar.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { notices.appendLine(it.readText()) }
                }
            }
        }
        val out = output.get().asFile
        out.parentFile.mkdirs()
        out.writeText(headings.append(notices).toString())
    }
}

subprojects {
    if (name in setOf("rive-paper", "rive-velocity", "rive-web")) {
        val external = configurations.getByName("runtimeClasspath").incoming.artifactView {
            componentFilter { id -> id is ModuleComponentIdentifier }
        }
        val notices = tasks.register<RuntimeNotices>("runtimeNotices") {
            libraries.from(external.files)
            coordinates.set(external.artifacts.resolvedArtifacts.map { artifacts ->
                artifacts.associate { it.file.name to it.id.componentIdentifier.displayName }
            })
            output.set(layout.buildDirectory.file("notices/RUNTIME_COMPONENTS.txt"))
        }
        tasks.withType<Jar>().configureEach {
            if (name == "shadowJar" || (project.name == "rive-web" && name == "jar")) {
                from(listOf(notices, rootProject.file("LICENSE"), rootProject.file("THIRD_PARTY_NOTICES"))) {
                    into("META-INF/rivecore")
                }
                if (project.name != "rive-velocity") {
                    from(rootProject.file("licenses")) { into("META-INF/rivecore/licenses") }
                }
            }
        }
    }
}

// Only final deployment archives and operator files belong in the private installation bundle.
val installDirectory = layout.buildDirectory.dir("installation")
val stageInstallation by tasks.registering(Sync::class) {
    group = "distribution"
    description = "Collect the two server plugins, standalone panel and installation guide."
    into(installDirectory)
    duplicatesStrategy = DuplicatesStrategy.FAIL
    from(project(":rive-paper").tasks.named<AbstractArchiveTask>("shadowJar").flatMap { it.archiveFile }) { into("paper") }
    from(project(":rive-velocity").tasks.named<AbstractArchiveTask>("shadowJar").flatMap { it.archiveFile }) { into("velocity") }
    from(project(":rive-web").tasks.named<Zip>("distZip").flatMap { it.archiveFile }) { into("web") }
    from("SETUP.md", "LICENSE", "THIRD_PARTY_NOTICES")
    doLast {
        val directory = installDirectory.get().asFile
        val lines = listOf("paper", "velocity", "web").map { component ->
            val archive = directory.resolve(component).listFiles()?.singleOrNull()
                ?: error("Expected one deployment archive for $component")
            val digest = MessageDigest.getInstance("SHA-256")
            DigestInputStream(archive.inputStream(), digest).use { it.transferTo(OutputStream.nullOutputStream()) }
            HexFormat.of().formatHex(digest.digest()) + "  " + archive.relativeTo(directory).invariantSeparatorsPath
        }
        directory.resolve("SHA256SUMS").writeText(lines.joinToString("\n", postfix = "\n"))
    }
}

val installationZip by tasks.registering(Zip::class) {
    group = "distribution"
    description = "Package the private RiveCore installation files."
    archiveBaseName.set("RiveCore")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    from(stageInstallation)
}

tasks.assemble { dependsOn(installationZip) }
