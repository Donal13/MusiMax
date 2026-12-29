import org.apache.tools.ant.filters.ReplaceTokens
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

val appVersion = "1.1.0"

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// The library of icons is 36 MB, of which MusiMax shows 60 icons. The program gets only those.
val usedIcons by tasks.registering {
    val libraries: FileCollection = configurations.compileClasspath.get()
    val classes = sourceSets.main.get().output.classesDirs
    val result = layout.buildDirectory.file("icons/material-icons.jar")
    inputs.files(libraries, classes)
    outputs.file(result)
    doLast {
        val icon = Regex("androidx/compose/material/icons/[a-z]+/(?:[a-z]+/)?[A-Za-z0-9_]+Kt")
        val used = HashSet<String>()
        fun look(code: ByteArray) = icon.findAll(code.toString(Charsets.ISO_8859_1)).forEach { used += it.value + ".class" }
        classes.asFileTree.forEach { look(it.readBytes()) }
        libraries.filter { it.name.startsWith("shared") }.forEach { jar ->
            ZipFile(jar).use { zip -> zip.entries().asSequence().filter { it.name.endsWith(".class") }.forEach { look(zip.getInputStream(it).readBytes()) } }
        }
        ZipFile(libraries.single { it.name.startsWith("material-icons-extended") }).use { zip ->
            ZipOutputStream(result.get().asFile.outputStream()).use { out ->
                for (name in used.sorted()) zip.getEntry(name)?.let {
                    out.putNextEntry(ZipEntry(name))
                    zip.getInputStream(it).copyTo(out)
                }
            }
        }
    }
}
configurations.runtimeClasspath { exclude("org.jetbrains.compose.material", "material-icons-extended") }

dependencies {
    runtimeOnly(files(usedIcons))
    runtimeOnly(libs.compose.material.icons.core)
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutines.swing)
    // Linux only: media keys, file dialogs and the dark theme all go through the desktop's message bus.
    implementation(libs.dbus.java)
    runtimeOnly(libs.dbus.java.unixsocket)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
}

compose.desktop {
    application {
        mainClass = "com.donnydon.musimax.MainKt"
        // For packaging, a JDK with jpackage; the one in Android Studio has none. Nothing else needs it.
        runCatching { javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(23)) }.get() }
            .onSuccess { javaHome = it.metadata.installationPath.asFile.path }
        jvmArgs += listOf(
            "-Dmusimax.version=$appVersion",
            // Small to begin with, and handed back when no longer needed: Java would take far more.
            "-Xms48m", "-Xmx640m", "-XX:+UseSerialGC", "-XX:MinHeapFreeRatio=10", "-XX:MaxHeapFreeRatio=25",
            "--enable-native-access=ALL-UNNAMED",
        )

        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "MusiMax"
            packageVersion = appVersion
            description = "MusiMax"
            vendor = "MusiMax"
            // Holds the native library of each system.
            appResourcesRootDir.set(layout.projectDirectory.dir("resources"))
            modules("jdk.unsupported")
            windows {
                iconFile.set(layout.projectDirectory.file("icons/musimax.ico"))
                menu = true
                shortcut = false
                perUserInstall = true
                dirChooser = false
                // Tells an update from another program. Never change it.
                upgradeUuid = "e7df8ff9-0d57-4369-881d-bb39eb535d1e"
            }
        }
    }
}

tasks.test {
    // They mostly wait for songs to play, and share nothing.
    maxParallelForks = 8
    // A folder with music in many formats, for FormatsTest. See tools/test-music.
    System.getenv("MUSIMAX_TEST_MUSIC")?.let { environment("MUSIMAX_TEST_MUSIC", it) }
    val system = if (System.getProperty("os.name").startsWith("Windows")) "windows-x64" else "linux-x64"
    systemProperty("compose.application.resources.dir", layout.projectDirectory.dir("resources/$system").asFile.path)
    // Or a new native library would count as tested already.
    inputs.dir("resources/$system")
}

// ---- Linux ---------------------------------------------------------------------------------------
// One .tar.gz with Java and everything else in it, which can be made on Windows too.

val linuxClasspath by configurations.creating {
    extendsFrom(configurations.implementation.get(), configurations.runtimeOnly.get())
    isCanBeConsumed = false
    val like = configurations.runtimeClasspath.get().attributes
    @Suppress("UNCHECKED_CAST")
    like.keySet().forEach { attributes.attribute(it as Attribute<Any>, like.getAttribute(it)!!) }
    exclude("org.jetbrains.compose.material", "material-icons-extended")
    exclude("org.jetbrains.skiko", "skiko-awt-runtime-windows-x64")
}
dependencies { linuxClasspath("org.jetbrains.compose.desktop:desktop-jvm-linux-x64:${libs.versions.composeMultiplatform.get()}") }

/** Puts together the parts of Java that MusiMax uses. */
val linuxRuntime by tasks.registering(Exec::class) {
    notCompatibleWithConfigurationCache("simpler this way")
    // On Linux any JDK will do. Elsewhere jlink also needs the Linux modules of the same version.
    val jdk = providers.gradleProperty("musimax.linux.jdk").orElse(providers.environmentVariable("JAVA_HOME")).getOrElse("")
    val modules = providers.gradleProperty("musimax.linux.jmods").getOrElse("$jdk/jmods")
    val result = layout.buildDirectory.dir("linux/runtime")
    inputs.property("from", "$jdk $modules")
    outputs.dir(result)
    doFirst { delete(result) }
    commandLine(
        "$jdk/bin/jlink", "--module-path", modules, "--add-modules", "java.base,java.desktop,java.logging,java.prefs,jdk.crypto.ec,jdk.security.auth,jdk.unsupported",
        "--strip-java-debug-attributes", "--no-header-files", "--no-man-pages", "--output", result.get().asFile.path,
    )
}

val packageLinux by tasks.registering(Tar::class) {
    notCompatibleWithConfigurationCache("simpler this way")
    group = "compose desktop"
    description = "Makes the download for Linux."
    archiveFileName = "MusiMax-$appVersion-linux-x64.tar.gz"
    destinationDirectory = layout.buildDirectory.dir("linux")
    compression = Compression.GZIP
    val program = Action<ConfigurableFilePermissions> { unix("755") }
    into("MusiMax-$appVersion") {
        from("linux") {
            include("musimax", "install.sh")
            // Unlike a filter by lines, this leaves the line ends as Linux wants them.
            filter<ReplaceTokens>("tokens" to mapOf("VERSION" to appVersion))
            filePermissions(program)
        }
        from("linux") { include("musimax.desktop") }
        from("icons") { include("musimax.svg") }
        into("lib") {
            from(tasks.jar, linuxClasspath)
            exclude("skiko-awt-runtime-*")
            // Some libraries of JetBrains and of Google have the same name.
            eachFile { if ("files-2.1" in file.path) name = "${file.parentFile.name.take(4)}-$name" }
            duplicatesStrategy = DuplicatesStrategy.FAIL
        }
        into("native") {
            from("resources/linux-x64")
            // Unpacked, or they would be at every start.
            from({ linuxClasspath.filter { it.name.startsWith("skiko-awt-runtime-linux") }.map(::zipTree) }) { include("libskiko-linux-x64.so") }
            from({ linuxClasspath.filter { it.name.startsWith("sqlite-bundled-jvm") }.map(::zipTree) }) { include("natives/linux_x64/*.so"); eachFile { path = path.replace("natives/linux_x64/", "") } }
            includeEmptyDirs = false
        }
        into("runtime") {
            from(linuxRuntime) { exclude("bin/**", "lib/jexec", "lib/jspawnhelper") }
            from(linuxRuntime) { include("lib/jspawnhelper"); filePermissions(program) }
            // Under its own name in the list of running programs.
            from(linuxRuntime) { include("bin/java"); rename { "musimax" }; filePermissions(program) }
        }
        into("licences") { from("native/ffmpeg") { include("COPYING.LGPLv2.1") } }
    }
}
