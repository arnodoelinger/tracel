package com.tracel.storage.lincheck

import com.tracel.engine.model.holder.HolderId
import com.tracel.storage.Interning
import org.jetbrains.lincheck.datastructures.IntGen
import org.jetbrains.lincheck.datastructures.ModelCheckingOptions
import org.jetbrains.lincheck.datastructures.Operation
import org.jetbrains.lincheck.datastructures.Param
import org.jetbrains.lincheck.datastructures.StressOptions
import org.junit.jupiter.api.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReferenceArray

@Param(name = "key", gen = IntGen::class, conf = "1:2")
class InterningLincheckTest {
    private val interning = Interning(compactAt = 1)

    private val events = AtomicReferenceArray<HolderId?>(SLOTS)
    private val ids = IntArray(SLOTS)
    private val claimed = AtomicInteger()

    private var applied = 0
    private var fence = 0
    private var fenceDue = false

    @Operation
    fun capture(@Param(name = "key") key: Int) {
        val holder = HolderId.Player(UUID(0, key.toLong()))
        interning.capturing {
            val id = interning.holderIdForCapture(holder)
            val slot = claimed.getAndIncrement()
            ids[slot] = id
            events.set(slot, holder)
        }
    }

    @Operation(nonParallelGroup = "storage")
    fun drain(): Boolean {
        if (fenceDue && interning.quiescent()) {
            fence = claimed.get()
            fenceDue = false
        }
        if (!fenceDue && applied >= fence && interning.retireProvisional()) fenceDue = true
        while (applied < claimed.get()) {
            val holder = events.get(applied) ?: break
            if (interning.provisionalValue(ids[applied]) != holder) return false
            applied++
        }
        return true
    }

    @Test
    @Suppress("DEPRECATION")
    fun modelChecking() = ModelCheckingOptions()
        .iterations(30)
        .invocationsPerIteration(1_000)
        .check(this::class)

    @Test
    @Suppress("DEPRECATION")
    fun stress() = StressOptions()
        .iterations(100)
        .invocationsPerIteration(10_000)
        .check(this::class)

    companion {
        private const val SLOTS = 64
    }
}
