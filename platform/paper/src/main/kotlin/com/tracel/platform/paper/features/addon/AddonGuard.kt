package com.tracel.platform.paper.features.addon

import com.tracel.engine.common.io.failed
import com.tracel.platform.common.util.units.millisSince
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

internal const val HANG_MILLIS = 5_000L
internal const val SLOW_MILLIS = 50L
internal const val STALL_MILLIS = 1_000L
internal const val LANE_CAPACITY = 4_096
private const val WATCH_MILLIS = 250L

/**
 * Keeps one addon's code from hurting `Tracel` plugin.
 */
internal class AddonGuard(
    private val addon: String,
    private val logger: Logger,
    private val trip: (String) -> Unit,
    private val hangMillis: Long = HANG_MILLIS,
    private val stallMillis: Long = STALL_MILLIS,
    private val excused: Boolean = false,
    lane: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + lane)
    private val calls = Channel<Pair<String, () -> Unit>>(LANE_CAPACITY)
    private val running = AtomicReference<Running?>()
    private val tripped = AtomicBoolean()
    private val warnedFull = AtomicBoolean()
    private val warnedSlow = AtomicBoolean()
    private val warnedStall = AtomicBoolean()

    @Volatile
    private var reported: Running? = null

    val isTripped: Boolean get() = tripped.get()

    private class Running(val what: String, val thread: Thread, val since: Long)

    init {
        scope.launch {
            for ([what, work] in calls) {
                running.set(Running(what, Thread.currentThread(), System.nanoTime()))
                try {
                    work()
                } catch (failure: Throwable) {
                    logger.failed("Addon \"$addon\" $what threw", failure, level = Level.SEVERE)
                } finally {
                    running.set(null)
                }
            }
        }
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(WATCH_MILLIS.milliseconds)
                val now = running.get() ?: continue
                val millis = millisSince(now.since)
                if (millis < hangMillis || now === reported) continue
                reported = now
                val stack = now.thread.stackTrace.joinToString("\n\tat ", prefix = "\n\tat ")
                fail("its ${now.what} has been running for $millis ms and still has not returned: $stack", true)
                if (tripped.get()) return@launch
            }
        }
    }

    /**
     * Runs [work] later, in order with this addon's other calls;
     * dropped once the addon is tripped or full.
     */
    fun later(what: String, work: () -> Unit) {
        if (tripped.get()) return
        if (calls.trySend(what to work).isSuccess) return
        if (warnedFull.compareAndSet(false, true)) {
            logger.warning("Addon \"$addon\" is $LANE_CAPACITY calls behind. Newer calls are dropped until it catches up.")
        }
    }

    /**
     * Runs [work] here and now, timed, and hands back what it returns or throws.
     *
     * Once the addon is tripped, nothing of it runs anymore.
     */
    fun <T> now(what: String, work: () -> T): T {
        if (tripped.get()) throw AddonTripped(addon)
        val start = System.nanoTime()
        try {
            return work()
        } finally {
            val millis = millisSince(start)
            when {
                millis >= stallMillis -> fail("its $what kept the caller waiting $millis ms.")
                millis >= SLOW_MILLIS && warnedSlow.compareAndSet(false, true) ->
                    logger.warning("Addon \"$addon\" $what took $millis ms. The caller waits on it, so keep it quick.")
            }
        }
    }

    override fun close() {
        tripped.set(true)
        calls.close()
        scope.cancel()
    }

    private fun fail(why: String, hang: Boolean = false) {
        if (excused) {
            if (hang || warnedStall.compareAndSet(false, true)) {
                logger.warning("Addon \"$addon\" would be disabled, but the admin excused it ($why).")
            }
            return
        }
        if (!tripped.compareAndSet(false, true)) return
        logger.severe("Addon \"$addon\" was disabled ($why).")
        trip(why)
    }
}

/**
 * An addon that was disabled for misbehaving was asked to run again.
 */
internal class AddonTripped(addon: String) : IllegalStateException("Addon \"$addon\" was disabled for misbehaving.")

/**
 * [inner] as the interface [I], every call with arguments run through
 * [AddonGuard.now] under [what].
 */
internal inline fun <reified I : Any> AddonGuard.guarded(what: String, inner: I): I =
    Proxy.newProxyInstance(I::class.java.classLoader, arrayOf(I::class.java)) { _, method, args ->
        if (args == null) {
            method.invoke(inner)
        } else {
            now("$what ${method.name}") {
                try {
                    method.invoke(inner, *args)
                } catch (failure: InvocationTargetException) {
                    throw failure.targetException
                }
            }
        }
    } as I
