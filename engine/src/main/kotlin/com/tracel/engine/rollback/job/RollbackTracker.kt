package com.tracel.engine.rollback.job

import com.tracel.engine.model.rollback.StructureStep
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.LongAdder
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext

/**
 * How far a rollback or an undo has come. Whoever wants to know runs it
 * with one in the context.
 *
 * It can be called off only while it is planned: from the first write on it
 * goes to its end.
 */
public class RollbackTracker(public val by: String? = null) : AbstractCoroutineContextElement(Key) {
    private enum class Stage { PLANNING, APPLYING, CALLED_OFF }

    private class Stretch(val from: Float, val to: Float, val steps: Long) {
        val done = LongAdder()

        val share: Float
            get() = if (steps == 0L) from else from + (to - from) * (done.sum().toFloat() / steps).coerceAtMost(1f)
    }

    private val stage = AtomicReference(Stage.PLANNING)
    private val found = LongAdder()

    @Volatile
    private var route = emptyList<PlanningPart>()

    @Volatile
    private var stretch = Stretch(0f, 0f, 0L)

    @Volatile
    public var alive: List<StructureStep> = emptyList(); internal set

    public val blocks: Long get() = found.sum()

    public val isPlanning: Boolean get() = stage.get() == Stage.PLANNING
    public val isCalledOff: Boolean get() = stage.get() == Stage.CALLED_OFF
    public val share: Float get() = stretch.share

    /**
     * Calls it off. Whoever does also cancels its coroutine.
     *
     * @return `false` if it is being applied already, and nothing was called off.
     */
    public fun callOff(): Boolean = stage.compareAndSet(Stage.PLANNING, Stage.CALLED_OFF)

    /**
     * The part of the work that runs now takes [steps] steps.
     */
    public fun expect(steps: Long) {
        stretch = Stretch(stretch.from, stretch.to, steps)
    }

    /**
     * [count] more steps are done.
     */
    public fun advance(count: Int): Unit = stretch.done.add(count.toLong())

    /**
     * Planning goes through [parts], and shares the bar among them.
     */
    internal fun route(parts: List<PlanningPart>) {
        route = parts
        found.reset()
    }

    internal fun found(blocks: Int) {
        found.add(blocks.toLong())
    }

    internal fun enter(part: PlanningPart) {
        val whole = route.sumOf { it.weight.toDouble() }.toFloat()
        val before = route.takeWhile { it != part }.sumOf { it.weight.toDouble() }.toFloat()
        if (part in route) stretch = Stretch(before / whole, (before + part.weight) / whole, 0L)
    }

    internal fun begin() {
        if (!stage.compareAndSet(Stage.PLANNING, Stage.APPLYING) && isCalledOff) throw CancellationException("Called off.")
        stretch = Stretch(0f, 1f, 0L)
    }

    public companion object Key : CoroutineContext.Key<RollbackTracker> {
        public suspend fun here(): RollbackTracker? = currentCoroutineContext()[Key]
    }
}

/**
 * The parts planning may go through, and how long each one takes
 * next to the others.
 */
internal enum class PlanningPart(val weight: Float) {
    CATCHING_UP(1f),
    HISTORY(1f),
    BLOCKS(3f),
    ORIGIN(14f),
    ITEMS(2f),
}
