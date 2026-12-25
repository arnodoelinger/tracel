package com.tracel.platform.common.util.concurrent

import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * One job per [P] at a time.
 */
public class ClickGate<P : Any>(
    private val repeat: Duration = 250.milliseconds,
    private val nanos: () -> Long = System::nanoTime,
) {
    private val states = ConcurrentHashMap<P, State>()

    private class Click(val target: Any, val start: (done: () -> Unit) -> Unit)

    private class State {
        var running: Any? = null
        var waiting: Click? = null
        var answered: Any? = null
        var answeredAt = 0L
    }

    /**
     * Starts the job for [target].
     */
    public fun click(who: P, target: Any, start: (done: () -> Unit) -> Unit) {
        val click = Click(target, start)
        var now: Click? = null
        states.compute(who) { _, found ->
            val state = found ?: State()
            when {
                state.running == target -> state.waiting = null
                state.running != null -> state.waiting = click
                state.answered == target && nanos() - state.answeredAt < repeat.inWholeNanoseconds -> Unit
                else -> {
                    state.running = target
                    now = click
                }
            }
            state
        }
        now?.let { run(who, it) }
    }

    /**
     * Drops whatever [who] had running or waiting.
     */
    public fun forget(who: P) {
        states.remove(who)
    }

    private fun run(who: P, click: Click) = click.start { finished(who) }

    private fun finished(who: P) {
        var next: Click? = null
        states.computeIfPresent(who) { _, state ->
            state.answered = state.running
            state.answeredAt = nanos()
            next = state.waiting
            state.waiting = null
            state.running = next?.target
            state
        }
        next?.let { run(who, it) }
    }
}
