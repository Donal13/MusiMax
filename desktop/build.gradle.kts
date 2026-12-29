import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

val appVersion = "1.0.0"

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutines.swing)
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
}
