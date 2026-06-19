import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

group = "br.jss"
version = "1.0-SNAPSHOT"

val appVersion = "1.0.1"

repositories {
    mavenCentral()
    maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
    google()
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.7.3")
}

compose.desktop {
    application {
        mainClass = "MainKt"

        // Expose the version to the running app via system property
        jvmArgs += listOf("-Dapp.version=$appVersion")

        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "SetFlagTeng"
            packageVersion = appVersion

            // Root for extra files bundled into the distribution.
            // Files under windows/ are copied into the app's resources/ dir.
            appResourcesRootDir.set(project.layout.projectDirectory.dir("appResources"))

            windows {
                iconFile.set(project.file("src/main/resources/icon.ico"))
                menuGroup = "SetFlagTeng"
                upgradeUuid = "a1b2c3d4-e5f6-7890-abcd-ef1234567890"
            }
        }
    }
}

// Copy adb binaries into appResources/windows/adb before any packaging task runs.
// The Compose Desktop plugin places files from appResources/windows/ into the
// app's resources/ directory, accessible at runtime via:
//   System.getProperty("compose.application.resources.dir")
tasks.register<Copy>("syncAdbToResources") {
    description = "Sync adb binaries into appResources/windows/adb for distribution"
    from("adb/adb")
    into("appResources/windows/adb")
}

tasks.matching { it.name in setOf("createDistributable", "createReleaseDistributable", "packageMsi", "packageReleaseMsi") }
    .configureEach { dependsOn("syncAdbToResources") }
