package com.tracel.platform.paper.capture

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.SpawnKind
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.capture.blame.DispenseCell
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.tick.GameClock
import com.tracel.platform.common.tick.tickMap
import com.tracel.platform.game.blame.Blame
import com.tracel.platform.game.blame.cell
import com.tracel.platform.game.blame.madeBy
import com.tracel.platform.game.capture.EntityCapture
import com.tracel.platform.game.cell
import com.tracel.platform.game.entity.isScenery
import com.tracel.platform.game.entity.logsWorldShape
import com.tracel.platform.game.entity.toShape
import com.tracel.platform.paper.server.block.spot
import com.tracel.platform.paper.server.entity.*
import com.tracel.platform.paper.server.entity.kind
import com.tracel.platform.paper.server.entity.toShape
import com.tracel.platform.paper.server.handle
import org.bukkit.Location
import org.bukkit.block.Block
import org.bukkit.entity.*
import org.bukkit.entity.Player
import org.bukkit.event.entity.*
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason
import org.bukkit.event.player.*
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Logger

private const val RECENT_TICKS = 100L
private const val PLACE_TICKS = 2L
private const val USE_TICKS = 30L
private const val USES_KEPT = 256
private const val USE_RADIUS_SQUARED = 9.0
private const val FRESH_TICKS = 5
private const val SWEEP_REACH = 8.0

/**
 * Says who is behind the entities that come. One event names the entity and another the hand,
 * before or after it, so both are kept in mind for a while.
 */
internal class Births(
    private val entities: EntityCapture,
    private val pending: PaperCaptures,
    private val logger: Logger,
) {
    private val makers = tickMap<UUID, HolderId>(RECENT_TICKS)
    private val shearers = tickMap<UUID, HolderId>(RECENT_TICKS)
    private val turned = tickMap<UUID, HolderId>(RECENT_TICKS)
    private val uses = ConcurrentHashMap<UUID, Use>()
    private val strangers = ConcurrentHashMap.newKeySet<String>()

    private class Use(val at: Location, val tick: Long)

    /**
     * [player] used what is in their hand at this [block].
     */
    fun used(player: Player, block: Block) {
        val now = GameClock.now()
        if (uses.size > USES_KEPT) uses.values.removeIf { now - it.tick > USE_TICKS }
        uses[player.uniqueId] = Use(block.location.add(0.5, 0.5, 0.5), now)
    }

    /**
     * [entity], once it comes, is the work of [player].
     */
    fun expect(entity: Entity, player: Player) {
        makers.put(entity.uniqueId, HolderId.Player(player.uniqueId))
    }

    /**
     * [player], or a dispenser if nobody, puts [entity] in the world.
     */
    fun placed(entity: Entity, player: Player?) {
        if (player == null) return
        expect(entity, player)
        entities.came(entity.handle, HolderId.Player(player.uniqueId))
    }

    /**
     * [player] shears [entity], which may turn into something else of it.
     */
    fun sheared(entity: Entity, player: Player) {
        shearers.put(entity.uniqueId, HolderId.Player(player.uniqueId))
    }

    /**
     * [entity] turns into [others]: the doing of [healer], of whoever sheared it or of whoever made it.
     */
    fun turned(entity: Entity, others: List<Entity>, healer: HolderId?) {
        val by = healer ?: shearers.remove(entity.uniqueId) ?: entity.handle.madeBy
        if (by == null) {
            for (other in others) entities.keepQuiet(other.uniqueId)
            return
        }
        entities.doomed(entity.handle, Blame(by))
        for (other in others) turned.put(other.uniqueId, by)
    }

    /**
     * [entity] comes to the world for this [reason].
     *
     * @return who is behind it, as far as anybody knows yet.
     */
    fun spawned(entity: Entity, reason: SpawnReason?): HolderId? {
        val made = entity.handle
        if (!made.logsWorldShape) {
            if (entity !is Item && entity !is Player && entity !is FallingBlock) note(entity)
            return null
        }
        if (entities.restoring || entities.hasCome(made) || entity.ticksLived > 0) return null
        val uuid = entity.uniqueId
        val from = entity.location
        val before = turned.remove(uuid) ?: DispenseCell.at(made.cell)?.takeIf {
            reason == SpawnReason.DISPENSE_EGG || made.isScenery && !isPutByHand(entity)
        }
        if (!made.isScenery && before == null && reason.kind() == SpawnKind.WORLD) return null
        val by = before
            ?: makers[uuid]
            ?: CommandRun.current?.who
            ?: ((entity as? AbstractArrow)?.shooter as? Player)?.let { HolderId.Player(it.uniqueId) }
            ?: TouchCell.sameTick(from.block.spot())?.let(HolderId::Player)
        if (entity is TNTPrimed) made.madeBy = by
        // An arrow out of a dispenser may hit before anybody claims it
        if (entity is AbstractArrow) made.madeBy = by ?: DispenseCell.at(made.cell)
        if (before != null || reason.kind() == SpawnKind.IMMEDIATE) {
            val who = by ?: usedNear(from)
            entities.came(made, who)
            return who
        }
        // The event that names the hand is yet to come
        val looks = made.toShape()
        val at = made.cell
        pending.later(from, PLACE_TICKS) {
            val who = makers.remove(uuid) ?: by ?: usedNear(from)
            if (who != null || entity !is LeashHitch) entities.came(
                entity = made,
                by = who,
                looks = looks,
                at = at,
            )
        }
        return by
    }

    /**
     * Looks a tick later for what [player] has just let out: not everything has an event.
     */
    fun lookAround(player: Player): Unit = pending.later(player) {
        for (entity in player.getNearbyEntities(SWEEP_REACH, SWEEP_REACH, SWEEP_REACH)) {
            if (runCatching { entity.ticksLived }.getOrDefault(Int.MAX_VALUE) > FRESH_TICKS) continue
            entities.came(entity.handle, HolderId.Player(player.uniqueId))
        }
    }

    private fun isPutByHand(entity: Entity): Boolean = makers[entity.uniqueId] != null ||
            TouchCell.sameTick(entity.location.block.spot()) != null || usedNear(entity.location) != null

    private fun usedNear(at: Location): HolderId? {
        val now = GameClock.now()
        return uses.entries
            .filter { [_, use] -> use.at.world == at.world && now - use.tick <= USE_TICKS }
            .minByOrNull { [_, use] -> use.at.distanceSquared(at) }
            ?.takeIf { [_, use] -> use.at.distanceSquared(at) <= USE_RADIUS_SQUARED }
            ?.let { [player, _] -> HolderId.Player(player) }
    }

    private fun note(entity: Entity) {
        val by = usedNear(entity.location) as? HolderId.Player ?: return
        val type = entity.type.key.toString()
        if (strangers.add(type)) logger.info("$type appeared beside ${by.uuid} using an item, and is not a kind the world log keeps.")
    }
}
