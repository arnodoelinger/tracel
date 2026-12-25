package com.tracel.platform.paper.features.maintenance

import com.tracel.platform.common.util.version.Version
import com.tracel.platform.common.util.version.isDevelopment
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ReleaseFeedTest {
    private fun release(tag: String, pre: Boolean = false, draft: Boolean = false) = """
        {"tag_name":"$tag","draft":$draft,"prerelease":$pre}
    """.trimIndent()

    private fun feed(vararg releases: String) = releases.joinToString(",", "[", "]")

    private fun version(text: String): Version = checkNotNull(Version.parse(text)) { text }

    @Test
    fun `newest release beats the running one`() {
        val found = ReleaseFeed.newest(feed(release("v1.1.0"), release("v1.2.0")), version("1.0.0"))
        assertEquals(version("1.2.0"), found?.version)
        assertEquals("https://modrinth.com/plugin/tracel/version/1.2.0", found?.page)
        assertEquals(found?.page, found?.download)
    }

    @Test
    fun `a dev build is recognised`() {
        assertEquals(true, version("1.0.0-dev").isDevelopment())
        assertEquals(false, version("1.0.0-preview.1").isDevelopment())
        assertEquals(false, version("1.0.0").isDevelopment())
    }

    @Test
    fun `nothing newer means nothing to say`() {
        assertNull(ReleaseFeed.newest(feed(release("v1.0.0")), version("1.0.0")))
    }

    @Test
    fun `an alpha is not offered to a stable server`() {
        assertNull(ReleaseFeed.newest(feed(release("v1.1.0-alpha", pre = true)), version("1.0.0")))
    }

    @Test
    fun `an alpha server is offered the next alpha`() {
        val found = ReleaseFeed.newest(feed(release("v1.0.0-beta", pre = true)), version("1.0.0-alpha"))
        assertEquals(version("1.0.0-beta"), found?.version)
    }

    @Test
    fun `drafts and junk are skipped`() {
        val body = feed(release("v2.0.0", draft = true), release("nightly"))
        assertNull(ReleaseFeed.newest(body, version("1.0.0")))
        assertNull(ReleaseFeed.newest("not json", version("1.0.0")))
    }
}
