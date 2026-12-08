package br.jss.filezire.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SemVerTest {

    private fun cmp(a: String, b: String): Int = assertNotNull(SemVer.compare(a, b), "esperava comparação entre '$a' e '$b'")

    @Test
    fun `numeric components compare numerically not lexically`() {
        assertTrue(cmp("2.10.0", "2.9.1") > 0)
        assertTrue(cmp("2.9.1", "2.10.0") < 0)
    }

    @Test
    fun `release is greater than prerelease`() {
        assertTrue(cmp("1.0.0", "1.0.0-rc1") > 0)
        assertTrue(cmp("1.0.0-rc1", "1.0.0") < 0)
    }

    @Test
    fun `prerelease identifiers follow semver precedence`() {
        assertTrue(cmp("1.0.0-alpha", "1.0.0-alpha.1") < 0)
        assertTrue(cmp("1.0.0-alpha.1", "1.0.0-beta") < 0)
        assertTrue(cmp("1.0.0-beta.2", "1.0.0-beta.11") < 0)
        assertTrue(cmp("1.0.0-rc.1", "1.0.0-beta.11") > 0)
    }

    @Test
    fun `v prefix and surrounding spaces are accepted`() {
        assertEquals(0, cmp("v2.3.1", "2.3.1"))
        assertEquals(0, cmp(" V2.3.1 ", "2.3.1"))
    }

    @Test
    fun `missing components are treated as zero`() {
        assertEquals(0, cmp("2.3", "2.3.0"))
        assertTrue(cmp("2.3.0.1", "2.3") > 0)
    }

    @Test
    fun `build metadata is ignored`() {
        assertEquals(0, cmp("1.2.3+build.7", "1.2.3+build.9"))
    }

    @Test
    fun `non semver numbers are not comparable`() {
        assertNull(SemVer.compare("Release Março", "2.3.1"))
        assertNull(SemVer.compare("2.3.1", "build-2024"))
        assertNull(SemVer.compare("", "1.0"))
        assertNull(SemVer.compare("1..2", "1.2"))
    }

    @Test
    fun `parse rejects more than four numeric components`() {
        assertNull(SemVer.parse("1.2.3.4.5"))
        assertNotNull(SemVer.parse("1.2.3.4"))
    }
}
