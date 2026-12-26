package com.tracel.platform.common.startup

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

class MinecraftVersionTest {
    @Test
    fun `26_1_2 parses to major 26, minor 1`() {
        assertEquals(MinecraftVersion(26, 1), MinecraftVersion.parse("26.1.2"))
        assertEquals(MinecraftVersion(26, 1), MinecraftVersion.parse("26.1.2-R0.1-SNAPSHOT"))
    }

    @Test
    fun `below 26_1 refuses`() {
        assertThrows(UnsupportedMinecraft::class.java) { MinecraftVersion.check("1.21.1", RecordingLogger()) }
    }

    @Test
    fun `26_1 starts normally`() {
        assertFalse(MinecraftVersion.check("26.1.2", RecordingLogger()))
    }

    @Test
    fun `newer than the newest tested is forward-compat`() {
        val logger = RecordingLogger()
        (val major, val minor) = MinecraftVersion.newest
        assertTrue(MinecraftVersion.check("$major.${minor + 1}.0", logger))
        assertTrue(logger.records.any { it.level == Level.WARNING })
    }

    @Test
    fun `garbage refuses`() {
        assertNull(MinecraftVersion.parse("not-a-version"))
        assertThrows(UnsupportedMinecraft::class.java) {
            MinecraftVersion.check("not-a-version", RecordingLogger())
        }
    }

    private class RecordingLogger : Logger("MinecraftVersionTest", null) {
        val records = mutableListOf<LogRecord>()

        init {
            setUseParentHandlers(false)
        }

        override fun log(record: LogRecord) {
            records += record
        }
    }
}
