package com.tracel.platform.paper.listener.support.redstone

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.tracel.annotations.Unstable
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.paper.bukkit.world.toExplosionOrigin
import com.tracel.platform.paper.util.concurrent.GameClock
import com.tracel.platform.paper.util.geometry.ExplosionOrigin
import org.bukkit.Location
import org.bukkit.World
import java.util.*
import java.util.concurrent.CopyOnWriteArrayList

@Unstable
class RedstoneTrigger {
    private data class Detonation(val origin: ExplosionOrigin, val causedBy: HolderId, val atTick: Long)

    private val presses: Cache<BlockKey, HolderId> = Caffeine.newBuilder()
        .ticker(GameClock.ticker)
        .expireAfterWrite(GameClock.span(TRIGGER_WINDOW_TICKS))
        .maximumSize(1_000)
        .build()
    private val creeperIgnitions: Cache<UUID, HolderId> = Caffeine.newBuilder()
        .ticker(GameClock.ticker)
        .expireAfterWrite(GameClock.span(IGNITION_WINDOW_TICKS))
        .maximumSize(1_000)
        .build()
    private val detonations = CopyOnWriteArrayList<Detonation>()
    private val dispenses = CopyOnWriteArrayList<Detonation>()

    fun recordPress(world: World, x: Int, y: Int, z: Int, causedBy: HolderId) {
        presses.put(BlockKey(world.uid, x, y, z), causedBy)
    }

    fun recordCreeperIgnition(creeper: UUID, causedBy: HolderId) {
        creeperIgnitions.put(creeper, causedBy)
    }

    fun creeperIgnitedBy(creeper: UUID): HolderId? = creeperIgnitions.getIfPresent(creeper)

    fun recentPressNear(world: World, x: Int, y: Int, z: Int): HolderId? {
        for ([dx, dy, dz] in NEIGHBOR_OFFSETS) {
            presses.getIfPresent(BlockKey(world.uid, x + dx, y + dy, z + dz))?.let { return it }
        }
        return null
    }

    fun recordExplosion(location: Location, causedBy: HolderId) {
        val now = GameClock.now()
        val origin = location.toExplosionOrigin() ?: return
        detonations.add(Detonation(origin, causedBy, now))
        detonations.removeIf { now - it.atTick > EXPLOSION_CHAIN_WINDOW_TICKS }
    }

    /**
     * A dispenser went off at [location], on account of [causedBy]: whoever pressed it, or the dispenser itself.
     */
    fun recordDispense(location: Location, causedBy: HolderId) {
        val now = GameClock.now()
        val origin = location.toExplosionOrigin() ?: return
        dispenses.add(Detonation(origin, causedBy, now))
        dispenses.removeIf { now - it.atTick > DISPENSE_WINDOW_TICKS }
    }

    /**
     * Who a dispenser's output near [location] is to be put down to: its flow, its shot, what it let loose.
     */
    fun recentDispenseNear(location: Location): HolderId? {
        val world = location.world ?: return null
        val now = GameClock.now()
        val radiusSq = DISPENSE_RADIUS * DISPENSE_RADIUS
        return dispenses
            .asSequence()
            .filter { it.origin.world == world.uid && now - it.atTick <= DISPENSE_WINDOW_TICKS }
            .filter { distanceSq(it, location) <= radiusSq }
            .maxByOrNull { it.atTick }
            ?.causedBy
    }

    fun recentExplosionNear(location: Location): HolderId? {
        val world = location.world ?: return null
        val now = GameClock.now()
        val radiusSq = EXPLOSION_CHAIN_RADIUS * EXPLOSION_CHAIN_RADIUS
        return detonations
            .asSequence()
            .filter { it.origin.world == world.uid && now - it.atTick <= EXPLOSION_CHAIN_WINDOW_TICKS }
            .filter { distanceSq(it, location) <= radiusSq }
            .maxByOrNull { it.atTick }
            ?.causedBy
    }

    private fun distanceSq(detonation: Detonation, location: Location): Double {
        val dx = detonation.origin.x - location.x
        val dy = detonation.origin.y - location.y
        val dz = detonation.origin.z - location.z
        return dx * dx + dy * dy + dz * dz
    }

    private data class BlockKey(val world: UUID, val x: Int, val y: Int, val z: Int)

    companion {
        private const val TRIGGER_WINDOW_TICKS = 200L
        private const val IGNITION_WINDOW_TICKS = 600L
        private const val EXPLOSION_CHAIN_WINDOW_TICKS = 60L
        private const val EXPLOSION_CHAIN_RADIUS = 6.0
        private const val DISPENSE_WINDOW_TICKS = 200L
        private const val DISPENSE_RADIUS = 8.0
        private val NEIGHBOR_OFFSETS = listOf(
            Triple(0, 0, 0),
            Triple(1, 0, 0), Triple(-1, 0, 0),
            Triple(0, 1, 0), Triple(0, -1, 0),
            Triple(0, 0, 1), Triple(0, 0, -1),
        )
    }
}
