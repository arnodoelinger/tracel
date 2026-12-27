package com.tracel.platform.common.capture.blame

import com.tracel.annotations.Unstable
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.tick.tickMap
import java.util.*

/**
 * The blocks players touched, for what the world does in answer: the torch off a broken wall,
 * the sand that falls when the block under it goes, the bed that blew up,
 * the cane that breaks a tick later.
 *
 * The game answers a change on a tick it fixes in advance: the same tick for what pops off,
 * one for cane and vines, two for whatever falls.
 *
 * A change counts as a player's only on that very beat after they touched the very cell or
 * one beside it; the answer is touched in turn, so a falling pillar stays theirs block by block.
 *
 * Anything off that beat is the world's own, however close they stood.
 */
@Unstable
public object TouchCell {
    private val byCell = tickMap<BlockPos, Mark>(KEEP_TICKS)
    private val falling = tickMap<UUID, UUID>(FALL_KEEP_TICKS, 4_096)
    private val hurting = tickMap<UUID, Hurt>(KEEP_TICKS, 4_096)

    // Memory hygiene only
    private const val KEEP_TICKS = 100L
    private const val FALL_KEEP_TICKS = 2_400L
    private const val HURT_BEAT = 40L

    private class Mark(val player: UUID, val tick: Long)

    private class Hurt(val player: UUID, val kind: String, val tick: Long)

    /**
     * [player] touched the block here now: broke, placed, clicked or lit it.
     */
    public fun remember(player: UUID, spot: LiveSpot) {
        byCell.put(spot.at, Mark(player, spot.now))
    }

    /**
     * [player] touched [all] of these, of one world, in the tick [now].
     */
    public fun rememberAll(player: UUID, all: List<BlockPos>, now: Long) {
        byCell.putAll(all, Mark(player, now))
    }

    /**
     * [player] touched every block within [radius] of this one now.
     */
    public fun rememberAround(player: UUID, spot: LiveSpot, radius: Int) {
        (val world, val x, val y, val z) = spot.at
        val cells = ArrayList<BlockPos>()
        for (dx in -radius..radius) for (dy in -radius..radius) for (dz in -radius..radius) {
            cells += BlockPos(world, x + dx, y + dy, z + dz)
        }
        rememberAll(player, cells, spot.now)
    }

    /**
     * Who touched this very block in this very tick.
     */
    public fun touched(spot: LiveSpot): UUID? = at(spot.at, spot.now)

    /**
     * Who set off what this block does now: whoever touched it, or a block beside it,
     * exactly as many ticks ago as the game takes to answer with this block.
     *
     * The block counts as touched by them now, so the chain goes on.
     *
     * Call before the change, because the answer depends on what the block still is.
     */
    public fun causeOf(spot: LiveSpot): UUID? = spot.answers.firstNotNullOfOrNull { causeOf(spot, it) }

    /**
     * Who set off what happens here in this tick, for things that have no delay
     * of their own.
     */
    public fun sameTick(spot: LiveSpot): UUID? = causeOf(spot, 0)

    /**
     * Who touched this very block no more than so many [ticks] ago.
     */
    public fun recent(spot: LiveSpot, ticks: Int): UUID? =
        byCell[spot.at]?.takeIf { spot.now - it.tick in 0..ticks }?.player

    /**
     * Who touched [at] or a block beside it in the last few seconds, for what is only
     * noticed later.
     */
    public fun lately(at: BlockPos): UUID? =
        byCell[at]?.player ?: at.around.firstNotNullOfOrNull { byCell[it]?.player }

    /**
     * [entity] came loose because of [player]; it is theirs wherever it lands.
     */
    public fun dropped(entity: UUID, player: UUID) {
        falling.put(entity, player)
    }

    /**
     * Who made [entity] come loose.
     */
    public fun dropperOf(entity: UUID): UUID? = falling[entity]

    /**
     * [entity] landed or broke; nothing of it is left to blame.
     */
    public fun landed(entity: UUID) {
        falling.remove(entity)
    }

    /**
     * Who is behind [entity] being hurt at its [feet]. A hurt of the same [kind] goes on
     * for a while, so all burning is to be one kind.
     */
    public fun hurt(entity: UUID, feet: LiveSpot, kind: String): UUID? {
        val at = feet.at
        val now = feet.now
        val first = near(at, now - 1) ?: near(at.copy(y = at.y + 1), now - 1) ?: near(at.copy(y = at.y - 1), now - 1)
        val who = first ?: hurting[entity]?.takeIf { now - it.tick in 0..HURT_BEAT && it.kind == kind }?.player
        if (who == null) hurting.remove(entity) else hurting.put(entity, Hurt(who, kind, now))
        return who
    }

    private fun causeOf(spot: LiveSpot, delay: Int): UUID? {
        val now = spot.now
        val by = near(spot.at, now - delay) ?: return null
        byCell.put(spot.at, Mark(by, now))
        return by
    }

    private fun near(at: BlockPos, tick: Long): UUID? = at(at, tick) ?: at.around.firstNotNullOfOrNull { at(it, tick) }

    private fun at(cell: BlockPos, tick: Long): UUID? = byCell[cell]?.takeIf { it.tick == tick }?.player
}
