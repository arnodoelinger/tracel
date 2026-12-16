package com.tracel.platform.paper.services.monitoring

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TickGovernorTest {
    private val ms = 1_000_000L

    private class Clock(var now: Long = 1_000_000_000L) : () -> Long {
        override fun invoke() = now
    }

    private fun budget(
        clock: Clock,
        settings: GovernorSettings = GovernorSettings(minNanos = 4 * 1_000_000L, maxNanos = 35 * 1_000_000L),
    ) =
        TickBudget(settings = { settings }, ledger = TickLedger(), clock = clock)

    @Test
    fun `the settings name the ceiling, up to a whole tick`() {
        val clock = Clock()
        val b = budget(clock, GovernorSettings(minNanos = 1 * ms, maxNanos = 80 * ms))
        b.roll(1, previousNanos = 10 * ms)
        assertEquals(50 * ms, b.allowedNanos)
        repeat(100) { b.roll(it + 2, previousNanos = 10 * ms) }
        assertEquals(50 * ms, b.allowedNanos)
    }

    @Test
    fun `a long tick that Tracel took a share of halves the budget and calm ticks give 4 ms back`() {
        val clock = Clock()
        val b = budget(clock)
        b.roll(1, 10 * ms)
        b.charge(30 * ms)
        b.roll(2, 80 * ms)
        assertEquals(17_500_000L, b.allowedNanos)
        b.charge(15 * ms)
        b.roll(3, 90 * ms)
        assertEquals(8_750_000L, b.allowedNanos)
        b.roll(4, 40 * ms)
        assertEquals(12_750_000L, b.allowedNanos)
        repeat(10) { b.roll(5 + it, 40 * ms) }
        assertEquals(35 * ms, b.allowedNanos)
    }

    @Test
    fun `a long tick with Tracel idle holds the level, it does not shrink it`() {
        val clock = Clock()
        val b = budget(clock)
        b.roll(1, 10 * ms)
        b.charge(2 * ms)
        b.roll(2, 1_000 * ms)
        assertEquals(35 * ms, b.allowedNanos)
        repeat(5) { b.roll(3 + it, 1_000 * ms) }
        assertEquals(35 * ms, b.allowedNanos)
    }

    @Test
    fun `a long tick with Tracel at 30 ms shrinks the level`() {
        val clock = Clock()
        val b = budget(clock)
        b.roll(1, 10 * ms)
        b.charge(30 * ms)
        b.roll(2, 70 * ms)
        assertEquals(17_500_000L, b.allowedNanos)
    }

    @Test
    fun `the budget never falls below the floor`() {
        val clock = Clock()
        val b = budget(clock)
        repeat(20) {
            b.roll(it, 500 * ms)
            b.charge(30 * ms)
        }
        assertEquals(4 * ms, b.allowedNanos)
    }

    @Test
    fun `ticks given under half the ceiling are counted`() {
        val clock = Clock()
        val ledger = TickLedger()
        val b = TickBudget(settings = { GovernorSettings(minNanos = 4 * ms) }, ledger = ledger, clock = clock)
        b.roll(1, 10 * ms)
        b.charge(30 * ms)
        b.roll(2, 80 * ms)
        b.charge(15 * ms)
        b.roll(3, 80 * ms)
        b.charge(5 * ms)
        b.roll(4, 40 * ms)
        assertEquals(1L, ledger.read().starvedTicks)
    }

    @Test
    fun `an unknown tick length leaves the regulator alone`() {
        val clock = Clock()
        val b = budget(clock)
        b.roll(1, 80 * ms)
        b.charge(30 * ms)
        b.roll(2, -1L)
        assertEquals(35 * ms, b.allowedNanos)
    }

    @Test
    fun `turns on one thread draw from one budget`() {
        val clock = Clock()
        val b = budget(clock)
        b.roll(1, 10 * ms)
        var started = 0
        repeat(10) {
            if (b.exhausted()) return@repeat
            started++
            b.begin()
            while (!b.exhausted()) clock.now += 100_000L
            b.end()
        }
        assertEquals(1, started)
        assertTrue(b.usedNanos() >= 35 * ms)
        assertTrue(b.usedNanos() <= 35 * ms + 100_000L)
    }

    @Test
    fun `an overshoot is subtracted from the next tick`() {
        val clock = Clock()
        val b = budget(clock)
        b.roll(1, 10 * ms)
        b.begin()
        clock.now += 45 * ms
        b.end()
        b.roll(2, 40 * ms)
        assertEquals(10 * ms, b.debtNanos)
        assertEquals(25 * ms, b.allowedNanos)
        b.roll(3, 40 * ms)
        assertEquals(0L, b.debtNanos)
        assertEquals(35 * ms, b.allowedNanos)
    }

    @Test
    fun `debt cannot push the budget under the floor, and what could not be paid waits`() {
        val clock = Clock()
        val b = budget(clock)
        b.roll(1, 10 * ms)
        b.charge(100 * ms)
        b.roll(2, 40 * ms)
        assertEquals(4 * ms, b.allowedNanos)
        assertEquals(65 * ms, b.debtNanos)
        b.roll(3, 40 * ms)
        assertEquals(34 * ms, b.debtNanos)
    }

    @Test
    fun `work that cannot wait is charged and never refused`() {
        val clock = Clock()
        val b = budget(clock)
        b.roll(1, 10 * ms)
        b.charge(40 * ms)
        assertTrue(b.exhausted())
        var ran = false
        b.forced {
            ran = true
            clock.now += 3 * ms
        }
        assertTrue(ran)
        assertEquals(43 * ms, b.usedNanos())
    }

    @Test
    fun `forced work inside a running turn is not counted twice`() {
        val clock = Clock()
        val b = budget(clock)
        b.roll(1, 10 * ms)
        b.begin()
        b.forced { clock.now += 5 * ms }
        b.end()
        assertEquals(5 * ms, b.usedNanos())
    }

    @Test
    fun `a look is refused once the tick is spent and runs in the next`() {
        val clock = Clock()
        val b = budget(clock)
        b.roll(1, 10 * ms)
        assertEquals("seen", b.tryRun { clock.now += 36 * ms; "seen" })
        assertNull(b.tryRun { "again" })
        b.roll(2, 40 * ms)
        assertEquals("seen", b.tryRun { "seen" })
    }

    @Test
    fun `without tick events a roll waits for the counter and a tick's worth of time`() {
        val clock = Clock()
        val b = budget(clock)
        b.sync(10)
        val first = b.currentTick
        clock.now += 20 * ms
        b.sync(11)
        assertEquals(first, b.currentTick)
        clock.now += 30 * ms
        b.sync(10)
        assertEquals(first, b.currentTick)
        b.sync(11)
        assertEquals(11, b.currentTick)
    }

    @Test
    fun `without tick events a gap well over 50 ms reads as a tick that ran long`() {
        val clock = Clock()
        val b = budget(clock)
        b.sync(1)
        clock.now += 50 * ms
        b.sync(2)
        assertEquals(35 * ms, b.allowedNanos)
        clock.now += 120 * ms
        b.sync(3)
        assertEquals(35 * ms, b.allowedNanos)
        b.charge(30 * ms)
        clock.now += 120 * ms
        b.sync(4)
        assertEquals(17_500_000L, b.allowedNanos)
        b.charge(30 * ms)
        clock.now += 5_000 * ms
        b.sync(104)
        assertFalse(b.levelNanos < 17_500_000L)
    }
}
