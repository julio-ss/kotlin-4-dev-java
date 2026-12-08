import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose)
}

dependencies {
    implementation(project(":shared"))

    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(libs.kotlinx.coroutines.swing)

    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.client.auth)
    implementation(libs.ktor.serialization.json)
    implementation(libs.jna.platform)

    testImplementation(kotlin("test"))
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.kotlinx.coroutines.test)
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.uiTest)
}

kotlin {
    jvmToolchain(17)
}

tasks.test {
    useJUnitPlatform()
}

compose.desktop {
    application {
        mainClass = "br.jss.filezire.client.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "FileZire"
            packageVersion = "1.0.0"
            description = "Repositório de imagens, SDKs e documentação técnica"
            vendor = "FileZire"
            // jdk.crypto.ec: TLS com curvas elípticas; java.naming/net.http: CIO + certificados; jdk.unsupported: JNA/coroutines
            modules("java.naming", "java.net.http", "jdk.crypto.ec", "jdk.unsupported", "jdk.accessibility")

            windows {
                // Nunca mude: é o que permite ao MSI novo atualizar o antigo em vez de instalar lado a lado.
                upgradeUuid = "8f0c6a39-5b2e-4f1d-9a77-2c4e1b6d3f10"
                menuGroup = "FileZire"
                shortcut = true
                menu = true
                perUserInstall = true // instala sem precisar de administrador
                dirChooser = false
            }
        }
    }
}
