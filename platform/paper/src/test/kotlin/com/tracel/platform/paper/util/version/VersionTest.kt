package com.tracel.platform.paper.util.version

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VersionTest {
    private fun version(text: String): Version = checkNotNull(Version.parse(text)) { text }

    @Test
    fun `loose versions fill in what is missing`() {
        assertEquals("26.3.0", version("26.3").toString())
        assertEquals("1.2.0", version("v1.2").toString())
        assertEquals("1.0.0", version("1").toString())
        val server = version("26.1.2-R0.1-SNAPSHOT")
        assertEquals(listOf(26, 1, 2), listOf(server.major, server.minor, server.patch))
        assertEquals("R0.1-SNAPSHOT", server.preRelease)
    }

    @Test
    fun `junk is not a version`() {
        for (text in listOf("", "not-a-version", "26w14a", "1.02", "V1.0.0", "1.0.0-", "1.0.0+", "1..0", "99999999999.0.0")) {
            assertNull(Version.parse(text), text)
        }
    }

    @Test
    fun `precedence follows the spec`() {
        val chain = listOf(
            "1.0.0-alpha", "1.0.0-alpha.1", "1.0.0-alpha.beta", "1.0.0-beta", "1.0.0-beta.2", "1.0.0-beta.11",
            "1.0.0-rc.1", "1.0.0", "1.0.1", "1.1.0", "2.0.0",
        ).map(::version)
        for ([lower, higher] in chain.zipWithNext()) assertTrue(lower < higher, "$lower < $higher")
        assertEquals(chain, chain.shuffled().sorted())
    }

    @Test
    fun `numbers longer than an int still order`() {
        assertTrue(version("1.0.0-99999999999") < version("1.0.0-100000000000"))
    }

    @Test
    fun `build metadata is kept but never counts`() {
        val a = version("1.0.0+a")
        val b = version("1.0.0+b")
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertEquals("1.0.0+a", a.toString())
        assertEquals("1.0.0-rc.1+build.5", version("1.0.0-rc.1+build.5").toString())
    }
}
