package com.tracel.platform.common.tick

import com.github.benmanes.caffeine.cache.Ticker
import com.tracel.platform.common.server.Ticks
import com.tracel.platform.common.util.concurrent.ExpiringMap
import com.tracel.platform.common.util.concurrent.ExpiringSet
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
public object GameClock {
    private val ticks = AtomicLong(System.currentTimeMillis() / MILLIS_PER_TICK)

    @Volatile
    private var running = false

    /**
     * The tick now.
     */
    public fun now(): Long = if (running) ticks.get() else System.currentTimeMillis() / MILLIS_PER_TICK

    /**
     * This clock as a `Caffeine` ticker, so `expireAfterWrite(Duration.ofMillis(ticks * 50))`
     * counts game ticks and not wall time.
     */
    public val ticker: Ticker = Ticker { now() * NANOS_PER_TICK }

    /**
     * [ticks] game ticks as the duration a [ticker] cache is told.
     */
    public fun span(ticks: Long): Duration = Duration.ofMillis(ticks * MILLIS_PER_TICK)

    /**
     * Counts [game] ticks from now on.
     */
    public fun start(game: Ticks) {
        ticks.set(System.currentTimeMillis() / MILLIS_PER_TICK)
        running = true
        game.every { val _ = ticks.incrementAndGet() }
    }
}

/**
 * An [ExpiringMap] whose entries last [ttlTicks] game ticks.
 */
public fun <K : Any, V : Any> tickMap(ttlTicks: Long, capacity: Int = Int.MAX_VALUE): ExpiringMap<K, V> =
    ExpiringMap(ttlTicks, capacity, GameClock::now)

/**
 * An [ExpiringSet] whose keys last [ttlTicks] game ticks.
 */
public fun <K : Any> tickSet(ttlTicks: Long, capacity: Int = Int.MAX_VALUE): ExpiringSet<K> =
    ExpiringSet(ttlTicks, capacity, GameClock::now)
