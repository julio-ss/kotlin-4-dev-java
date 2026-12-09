import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// FileZire Servidor: app de bandeja do Windows que hospeda o servidor (PostgreSQL embutido),
// mostra se está online, quem está conectado e publica o endereço na internet via Tailscale Funnel.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose)
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":server"))
    implementation(project(":client")) // tema, seletor de pastas nativo e utilitários do Windows

    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.embedded.postgres)
    implementation(libs.jna.platform)
    implementation(libs.logback)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.exposed.core)
    implementation(libs.exposed.jdbc)
    implementation(libs.exposed.java.time)

    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.uiTest)
}

// O servidor só roda no Windows: deixa de fora o PostgreSQL de Linux/Mac (~150 MB a menos no instalador).
configurations.matching { it.name == "runtimeClasspath" }.configureEach {
    listOf("darwin-amd64", "linux-amd64", "linux-amd64-alpine").forEach {
        exclude(group = "io.zonky.test.postgres", module = "embedded-postgres-binaries-$it")
    }
}

kotlin {
    jvmToolchain(17)
}

tasks.test {
    useJUnitPlatform()
}

compose.desktop {
    application {
        mainClass = "br.jss.filezire.host.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "FileZire Servidor"
            packageVersion = "1.0.0"
            description = "Servidor do FileZire"
            vendor = "FileZire"
            includeAllModules = true // Netty, JDBC, Hikari, PostgreSQL embutido: mais simples que listar módulos

            windows {
                // Nunca mude: permite ao MSI novo atualizar o antigo.
                upgradeUuid = "3d6f0f2e-8c41-4b7e-9f0a-5a2c7e19b4d8"
                menuGroup = "FileZire"
                shortcut = true
                menu = true
                perUserInstall = true
                dirChooser = false
            }
        }
    }
}
