package br.jss.filezire.host

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HostDirsTest {

    @Test
    fun `moves 1_0_x data out of the install folder and leaves the program alone`() {
        val base = Files.createTempDirectory("filezire-dirs")
        val old = base.resolve("FileZire Servidor").also { Files.createDirectories(it.resolve("pg/data")); Files.createDirectories(it.resolve("app")) }
        Files.writeString(old.resolve("settings.json"), "{\"port\":19000}")
        Files.writeString(old.resolve("jwt.secret"), "s3cr3t")
        val new = base.resolve("FileZire Servidor Dados")

        HostDirs.migrateFrom(old, new)

        assertEquals(19000, HostSettings.load(HostDirs(new)).port)
        assertEquals("s3cr3t", HostDirs(new).jwtSecret())
        assertTrue(Files.isDirectory(new.resolve("pg/data")))
        assertFalse(Files.exists(old.resolve("settings.json")))
        assertTrue(Files.isDirectory(old.resolve("app")))
        assertFalse(Files.exists(new.resolve("app")))
    }

    @Test
    fun `does not touch existing data in the new folder`() {
        val base = Files.createTempDirectory("filezire-dirs")
        val old = base.resolve("old").also { Files.createDirectories(it) }
        val new = base.resolve("new").also { Files.createDirectories(it) }
        Files.writeString(old.resolve("settings.json"), "{\"port\":19000}")
        Files.writeString(new.resolve("settings.json"), "{\"port\":18080}")

        HostDirs.migrateFrom(old, new)

        assertEquals(18080, HostSettings.load(HostDirs(new)).port)
        assertTrue(Files.exists(old.resolve("settings.json")))
    }
}
