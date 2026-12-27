package com.tracel.platform.common.monitoring

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HealthTest {
    private val gib = 1L shl 30

    @Test
    fun `a rollback is sized by the records it takes back`() {
        assertEquals(RollbackSize.TINY, RollbackSize.of(1_023))
        assertEquals(RollbackSize.SMALL, RollbackSize.of(1_024))
        assertEquals(RollbackSize.MEDIUM, RollbackSize.of(10_240))
        assertEquals(RollbackSize.LARGE, RollbackSize.of(102_400))
        assertEquals(RollbackSize.HUGE, RollbackSize.of(1_024_000))
        assertEquals(RollbackSize.HUGE, RollbackSize.of(Long.MAX_VALUE))
    }

    @Test
    fun `disk levels go by the free space, however big the disk`() {
        val total = 1000 * gib
        assertEquals(DiskLevel.OK, DiskLevel.of(4 * gib, total))
        assertEquals(DiskLevel.LOW, DiskLevel.of(4 * gib - 1, total))
        assertEquals(DiskLevel.LOW, DiskLevel.of(2 * gib, total))
        assertEquals(DiskLevel.CRITICAL, DiskLevel.of(2 * gib - 1, total))
        assertEquals(DiskLevel.CRITICAL, DiskLevel.of(0, total))
        assertEquals(DiskLevel.OK, DiskLevel.of(0, 0))
    }

    @Test
    fun `below 256 MB free the server may not run`() {
        val total = 1000 * gib
        assertEquals(false, DiskLevel.fatal(gib / 4, total))
        assertEquals(true, DiskLevel.fatal(gib / 4 - 1, total))
        assertEquals(true, DiskLevel.fatal(0, total))
        assertEquals(false, DiskLevel.fatal(0, 0))
    }

    @Test
    fun `the worst state wins`() {
        assertEquals(Health.OK, Health.of(false, 12.0, null, DiskLevel.OK))
        assertEquals(Health.FORWARD_COMPATIBLE, Health.of(true, 12.0, 100, DiskLevel.OK))
        assertEquals(Health.HIGH_LOAD, Health.of(true, HIGH_MSPT, 100, DiskLevel.OK))
        assertEquals(Health.DEGRADED, Health.of(true, 45.0, LAG_MILLIS, DiskLevel.OK))
        assertEquals(Health.LOW_DISK, Health.of(false, 45.0, null, DiskLevel.LOW))
        assertEquals(Health.DEGRADED, Health.of(false, null, LAG_MILLIS, DiskLevel.LOW))
        assertEquals(Health.CRITICAL_DISK, Health.of(true, 45.0, LAG_MILLIS, DiskLevel.CRITICAL))
        assertEquals(Health.WRITES_STOPPED, Health.of(true, 45.0, LAG_MILLIS, DiskLevel.CRITICAL, writesStopped = true))
    }

    @Test
    fun `a queue that settled in time is not late`() {
        assertEquals(Health.OK, Health.of(false, null, LAG_MILLIS - 1, DiskLevel.OK))
    }
}
