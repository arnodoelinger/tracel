package com.tracel.platform.paper.util.concurrent

import com.github.benmanes.caffeine.cache.Ticker
import org.bukkit.Bukkit
import org.bukkit.plugin.Plugin
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong

private const val MILLIS_PER_TICK = 50L
private const val NANOS_PER_TICK = MILLIS_PER_TICK * 1_000_000L

/**
 * Game ticks, counted by the server's global tick and not by the wall clock, so a window of "two
 * seconds" is forty ticks of the game however long the server takes to run them.
 *
 * Starts from the wall clock in ticks and goes on from there, so values stay comparable
 * across [start], and tell the time by the wall clock until it is started.
 */
internal object GameClock {
    private val ticks = AtomicLong(System.currentTimeMillis() / MILLIS_PER_TICK)

    @Volatile
    private var running = false

    /**
     * The tick now.
     */
    fun now(): Long = if (running) ticks.get() else System.currentTimeMillis() / MILLIS_PER_TICK

    /**
     * This clock as a `Caffeine` ticker, so `expireAfterWrite(Duration.ofMillis(ticks * 50))`
     * counts game ticks and not wall time.
     */
    val ticker: Ticker = Ticker { now() * NANOS_PER_TICK }

    /**
     * [ticks] game ticks as the duration a [ticker] cache is told.
     */
    fun span(ticks: Long): Duration = Duration.ofMillis(ticks * MILLIS_PER_TICK)

    /**
     * Counts a tick from the global region's own tick, on `Paper` and on `Folia`.
     */
    fun start(plugin: Plugin) {
        ticks.set(System.currentTimeMillis() / MILLIS_PER_TICK)
        running = true
        Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, { ticks.incrementAndGet() }, 1L, 1L)
    }
}

/**
 * An [ExpiringMap] whose entries last [ttlTicks] game ticks.
 */
internal fun <K : Any, V : Any> tickMap(ttlTicks: Long, capacity: Int = Int.MAX_VALUE): ExpiringMap<K, V> =
    ExpiringMap(ttlTicks, capacity, GameClock::now)

/**
 * An [ExpiringSet] whose keys last [ttlTicks] game ticks.
 */
internal fun <K : Any> tickSet(ttlTicks: Long, capacity: Int = Int.MAX_VALUE): ExpiringSet<K> =
    ExpiringSet(ttlTicks, capacity, GameClock::now)
