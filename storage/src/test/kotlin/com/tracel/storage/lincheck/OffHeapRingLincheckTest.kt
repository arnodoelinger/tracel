package com.tracel.storage.lincheck

import com.tracel.storage.ffm.OffHeapRing
import org.jetbrains.lincheck.datastructures.IntGen
import org.jetbrains.lincheck.datastructures.Operation
import org.jetbrains.lincheck.datastructures.Param
import org.jetbrains.lincheck.datastructures.StressOptions
import org.junit.jupiter.api.Test

class OffHeapRingLincheckTest {
    private val ring = OffHeapRing(CAPACITY)

    @Operation
    fun claim(@Param(gen = IntGen::class, conf = "1:3") count: Int): Long = ring.claim(count)

    @Operation(nonParallelGroup = "consumer")
    fun releaseAll() = ring.release(ring.claimCursor())

    @Test
    @Suppress("DEPRECATION")
    fun stress() = StressOptions()
        .iterations(100)
        .invocationsPerIteration(20_000)
        .check(this::class)

    companion {
        private const val CAPACITY = 4
    }
}
