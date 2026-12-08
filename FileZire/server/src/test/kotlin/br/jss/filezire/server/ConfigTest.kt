package br.jss.filezire.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConfigTest {

    private val base = mapOf(
        "FILEZIRE_DB_URL" to "jdbc:postgresql://localhost/filezire",
        "FILEZIRE_DB_USER" to "filezire",
        "FILEZIRE_JWT_SECRET" to "x".repeat(32),
    )

    @Test
    fun `applies defaults`() {
        val c = Config.fromEnv(base)
        assertEquals(8080, c.port)
        assertEquals(Config.DEFAULT_PART_SIZE, c.partSize)
        assertEquals(Config.DEFAULT_MIN_FREE_BYTES, c.minFreeBytes)
        assertEquals("admin", c.adminLogin)
        assertNull(c.adminPassword)
        assertNull(c.tls)
    }

    @Test
    fun `tls switches default port and requires password`() {
        val withTls = base + ("FILEZIRE_TLS_KEYSTORE" to "keystore.p12") + ("FILEZIRE_TLS_KEYSTORE_PASSWORD" to "s")
        assertEquals(8443, Config.fromEnv(withTls).port)
        assertFailsWith<ConfigException> { Config.fromEnv(base + ("FILEZIRE_TLS_KEYSTORE" to "keystore.p12")) }
    }

    @Test
    fun `rejects short or missing jwt secret`() {
        val e = assertFailsWith<ConfigException> { Config.fromEnv(base + ("FILEZIRE_JWT_SECRET" to "curto")) }
        assertTrue("32" in e.message!!)
        assertFailsWith<ConfigException> { Config.fromEnv(base - "FILEZIRE_JWT_SECRET") }
    }

    @Test
    fun `rejects invalid part size`() {
        assertFailsWith<ConfigException> { Config.fromEnv(base + ("FILEZIRE_PART_SIZE" to "abc")) }
        assertFailsWith<ConfigException> { Config.fromEnv(base + ("FILEZIRE_PART_SIZE" to "1024")) }
    }
}
