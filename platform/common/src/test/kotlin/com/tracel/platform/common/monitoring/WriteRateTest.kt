package com.tracel.platform.common.monitoring

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class WriteRateTest {
    @Test
    fun `the write rate is read between the first and last sample`() {
        var now = 0L
        var count = 0L
        val rate = WriteRate({ count }, keep = 3, clock = { now })
        assertNull(rate.perSecond())
        rate.sample()
        now += 5_000
        count += 500
        rate.sample()
        assertEquals(100.0, rate.perSecond()!!, 0.001)
        repeat(3) {
            now += 5_000
            count += 1_000
            rate.sample()
        }
        assertEquals(200.0, rate.perSecond()!!, 0.001)
    }
}
