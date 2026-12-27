package com.tracel.platform.common.capture.blame

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.tracel.annotations.Unstable
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.tick.GameClock
import com.tracel.platform.common.util.geometry.Place
import java.util.*
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Who lit which creeper, fired which dispenser and set off which blast, for the explosions
 * that follow.
 */
@Unstable
public class RedstoneTrigger {
    private val creeperIgnitions: Cache<UUID, HolderId> = Caffeine.newBuilder()
        .ticker(GameClock.ticker)
        .expireAfterWrite(GameClock.span(IGNITION_WINDOW_TICKS))
        .maximumSize(1_000)
        .build()
    private val detonations = CopyOnWriteArrayList<Detonation>()
    private val dispenses = CopyOnWriteArrayList<Detonation>()

    private class Detonation(val origin: Place, val causedBy: HolderId, val atTick: Long)

    public fun recordCreeperIgnition(creeper: UUID, causedBy: HolderId) {
        creeperIgnitions.put(creeper, causedBy)
    }

    public fun creeperIgnitedBy(creeper: UUID): HolderId? = creeperIgnitions.getIfPresent(creeper)

    public fun recordExplosion(from: Place, causedBy: HolderId): Unit =
        detonations.note(from, causedBy, EXPLOSION_CHAIN_WINDOW_TICKS)

    /**
     * A dispenser went off [at] this place, on account of [causedBy]: whoever pressed it,
     * or the dispenser itself.
     */
    public fun recordDispense(at: Place, causedBy: HolderId): Unit =
        dispenses.note(at, causedBy, DISPENSE_WINDOW_TICKS)

    /**
     * Who a dispenser's output near [place] is to be put down to: its flow, its shot,
     * what it let loose.
     */
    public fun recentDispenseNear(place: Place): HolderId? =
        dispenses.latestNear(place, DISPENSE_WINDOW_TICKS, DISPENSE_RADIUS)

    public fun recentExplosionNear(place: Place): HolderId? =
        detonations.latestNear(place, EXPLOSION_CHAIN_WINDOW_TICKS, EXPLOSION_CHAIN_RADIUS)

    private fun MutableList<Detonation>.note(origin: Place, by: HolderId, window: Long) {
        val now = GameClock.now()
        add(Detonation(origin, by, now))
        removeIf { now - it.atTick > window }
    }

    private fun List<Detonation>.latestNear(place: Place, window: Long, radius: Double): HolderId? {
        val now = GameClock.now()
        return filter { it.origin.world == place.world && now - it.atTick <= window }
            .filter { it.origin.distanceSq(place) <= radius * radius }
            .maxByOrNull { it.atTick }
            ?.causedBy
    }

    companion {
        private const val IGNITION_WINDOW_TICKS = 600L
        private const val EXPLOSION_CHAIN_WINDOW_TICKS = 60L
        private const val EXPLOSION_CHAIN_RADIUS = 6.0
        private const val DISPENSE_WINDOW_TICKS = 200L
        private const val DISPENSE_RADIUS = 8.0
    }
}
