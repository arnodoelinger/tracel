package com.tracel.platform.paper.listener.support.cell

import com.tracel.annotations.Unstable
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.paper.bukkit.server.BlockClock
import com.tracel.platform.paper.cartridges.mechanics.answerDelay
import com.tracel.platform.paper.util.concurrent.tickMap
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Entity
import org.bukkit.event.entity.EntityDamageEvent.DamageCause
import java.util.UUID

/**
 * The blocks players touched, for what the world does in answer: the torch off a broken wall,
 * the sand that falls when the block under it goes, the bed that blew up,
 * the cane that breaks a tick later.
 *
 * The game answers a change on a tick it fixes in advance: the same tick for what pops off,
 * one for cane and vines, two for whatever falls.
 *
 * A change counts as a player's only on exactly that tick after they touched the very cell or
 * one beside it; the answer is touched in turn, so a falling pillar stays theirs block by block.
 *
 * Anything off that beat is the world's own, however close they stood.
 */
@Unstable
internal object TouchCell {
    private val NEIGHBOURS = BlockFace.entries.filter { it.isCartesian }
    private val BURNS = setOf(DamageCause.LAVA, DamageCause.FIRE, DamageCause.FIRE_TICK)
    private val byCell = tickMap<Cell, Mark>(KEEP_TICKS)
    private val falling = tickMap<UUID, UUID>(FALL_KEEP_TICKS, 4_096)
    private val hurting = tickMap<UUID, Hurt>(KEEP_TICKS, 4_096)

    // Memory hygiene only
    private const val KEEP_TICKS = 100L
    private const val FALL_KEEP_TICKS = 2_400L
    private const val HURT_BEAT = 40L

    private data class Cell(val world: UUID, val x: Int, val y: Int, val z: Int)

    private class Mark(val player: UUID, val tick: Long)

    private class Hurt(val player: UUID, val cause: DamageCause, val tick: Long)

    /**
     * [player] touched [block] now: broke, placed, clicked or lit it.
     */
    fun remember(player: UUID, block: Block) {
        byCell.put(cell(block), Mark(player, BlockClock.now(block.world)))
    }

    /**
     * [player] touched all of [blocks], of one world, now.
     */
    fun rememberAll(player: UUID, blocks: List<Block>) {
        val world = blocks.firstOrNull()?.world ?: return
        byCell.putAll(blocks.map(::cell), Mark(player, BlockClock.now(world)))
    }

    /**
     * [player] touched every block within [radius] of [block] now.
     */
    fun rememberAround(player: UUID, block: Block, radius: Int) {
        val world = block.world.uid
        val mark = Mark(player, BlockClock.now(block.world))
        val cells = ArrayList<Cell>()
        for (dx in -radius..radius) for (dy in -radius..radius) for (dz in -radius..radius) {
            cells += Cell(world, block.x + dx, block.y + dy, block.z + dz)
        }
        byCell.putAll(cells, mark)
    }

    /**
     * Who touched [block] itself in this very tick.
     */
    fun touched(block: Block): UUID? = at(cell(block), BlockClock.now(block.world))

    /**
     * Who set off what [block] does now: whoever touched it, or a block beside it,
     * exactly as many ticks ago as the game takes to answer with this block.
     *
     * The block counts as touched by them now, so the chain goes on.
     *
     * Call before the change, because the answer depends on what the block still is.
     */
    fun causeOf(block: Block): UUID? = causeOf(block, block.answerDelay())

    /**
     * Who set off what happens at [block] in this tick, for things that have no delay
     * of their own.
     */
    fun sameTick(block: Block): UUID? = causeOf(block, 0)

    /**
     * Who touched [at] or a block beside it in the last few seconds, for what is only noticed later.
     */
    fun lately(at: BlockPos): UUID? {
        val here = Cell(at.world.uuid, at.x, at.y, at.z)
        byCell[here]?.let { return it.player }
        for (face in NEIGHBOURS) {
            byCell[here.copy(x = here.x + face.modX, y = here.y + face.modY, z = here.z + face.modZ)]?.let { return it.player }
        }
        return null
    }

    /**
     * [entity] came loose because of [player]; it is theirs wherever it lands.
     */
    fun dropped(entity: Entity, player: UUID) {
        falling.put(entity.uniqueId, player)
    }

    /**
     * Who made [entity] come loose.
     */
    fun dropperOf(entity: Entity): UUID? = falling[entity.uniqueId]

    /**
     * [entity] landed or broke; nothing of it is left to blame.
     */
    fun landed(entity: Entity) {
        falling.remove(entity.uniqueId)
    }

    /**
     * Who is behind [cause] hurting [entity].
     */
    fun hurt(entity: Entity, cause: DamageCause): UUID? {
        val now = BlockClock.now(entity.world)
        val feet = entity.location.block
        val first = near(feet, now - 1) ?: near(feet.getRelative(BlockFace.UP), now - 1)
            ?: near(feet.getRelative(BlockFace.DOWN), now - 1)
        val who = first ?: hurting[entity.uniqueId]?.takeIf { it.goesOn(cause, now) }?.player
        if (who == null) hurting.remove(entity.uniqueId) else hurting.put(entity.uniqueId, Hurt(who, cause, now))
        return who
    }

    private fun Hurt.goesOn(next: DamageCause, now: Long): Boolean =
        now - tick in 0..HURT_BEAT && (next == cause || next in BURNS && cause in BURNS)

    private fun causeOf(block: Block, delay: Int): UUID? {
        val now = BlockClock.now(block.world)
        val here = cell(block)
        val by = near(block, now - delay) ?: return null
        byCell.put(here, Mark(by, now))
        return by
    }

    private fun near(block: Block, tick: Long): UUID? {
        at(cell(block), tick)?.let { return it }
        for (face in NEIGHBOURS) at(cell(block.getRelative(face)), tick)?.let { return it }
        return null
    }

    private fun at(cell: Cell, tick: Long): UUID? = byCell[cell]?.takeIf { it.tick == tick }?.player

    private fun cell(block: Block) = Cell(block.world.uid, block.x, block.y, block.z)
}
