package com.tracel.platform.paper.listener.support.cell

import com.tracel.annotations.Unstable
import com.tracel.platform.paper.cartridges.fluid.fluidOf
import com.tracel.platform.paper.bukkit.server.BlockClock
import com.tracel.platform.paper.util.concurrent.tickMap
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import java.util.UUID

/**
 * Whose water or lava is where, and who stirred it.
 *
 * Fluid poured from a bucket or let out of a broken block is its player's,
 * and stays theirs cell by cell as it spreads; a cell natural fluid flows into
 * is nobody's again. A fluid the player only disturbed, a source taken, a dam broken,
 * a flow cut, answers on the tick the game fixes for it: five for water, lava's own.
 *
 * Off that beat nothing is theirs.
 */
@Unstable
internal object FluidCell {
    private val NEIGHBOURS = BlockFace.entries.filter { it.isCartesian }

    private val owners = tickMap<Cell, Owner>(OWN_KEEP_TICKS)
    private val stirs = tickMap<Cell, Stir>(STIR_KEEP_TICKS)

    // Memory hygiene only
    private const val OWN_KEEP_TICKS = 12_000L

    // TODO coral answers last, a hundred ticks at most; should be reviewed in future i think
    private const val STIR_KEEP_TICKS = 200L

    private const val LAVA_SPREAD_SLOWDOWN = 4
    private const val CORAL_DIES_FROM = 60L
    private const val CORAL_DIES_UNTIL = 99L

    private data class Cell(val world: UUID, val x: Int, val y: Int, val z: Int)

    private class Owner(val player: UUID, val fluid: Material)

    private class Stir(val player: UUID, val tick: Long)

    /**
     * [player] put [fluid] into [block]: a bucket emptied, ice broken, a waterlogged block taken.
     */
    fun poured(player: UUID, block: Block, fluid: Material) {
        owners.put(cell(block), Owner(player, fluid))
        stirred(player, block)
    }

    /**
     * [player] changed [block] now, and the surrounding fluid will answer.
     */
    fun stirred(player: UUID, block: Block) {
        stirs.put(cell(block), Stir(player, BlockClock.now(block.world)))
    }

    /**
     * [player] took the fluid out of [block].
     */
    fun taken(player: UUID, block: Block) {
        owners.remove(cell(block))
        stirred(player, block)
    }

    /**
     * Whose fluid is in [block], or is on its way in.
     */
    fun ownerOf(block: Block): UUID? {
        val at = cell(block)
        val owner = owners[at] ?: return null
        val held = fluidOf(block)
        if (held == null || held == owner.fluid) return owner.player
        owners.remove(at)
        return null
    }

    /**
     * Fluid flows from [from] into [to].
     */
    fun flowed(from: Block, to: Block): UUID? {
        val fluid = fluidOf(from)
        val by = ownerOf(from) ?: fluid?.let { answer(from, it) }
        if (by != null && fluid != null) owners.put(cell(to), Owner(by, fluid)) else owners.remove(cell(to))
        return by
    }

    /**
     * The fluid in [block] rose or fell: its owner's doing,
     * or the answer to whoever stirred it.
     */
    fun levelChanged(block: Block): UUID? {
        val fluid = fluidOf(block) ?: return ownerOf(block)
        return ownerOf(block) ?: answer(block, fluid)
    }

    /**
     * Whose fluid met another here and set into stone: the one in [block]
     * or one beside it.
     */
    fun mixedBy(block: Block): UUID? =
        ownerOf(block) ?: NEIGHBOURS.firstNotNullOfOrNull { ownerOf(block.getRelative(it)) }

    /**
     * Who dried out the coral in [block].
     */
    fun driedBy(block: Block): UUID? {
        val now = BlockClock.now(block.world)
        for (face in NEIGHBOURS) {
            val stir = stirs[cell(block.getRelative(face))] ?: continue
            if (now - stir.tick in CORAL_DIES_FROM..CORAL_DIES_UNTIL) return stir.player
        }
        return null
    }

    private fun answer(block: Block, fluid: Material): UUID? {
        val now = BlockClock.now(block.world)
        val delay = if (fluid == Material.LAVA) BlockClock.lavaDelay(block.world) else BlockClock.WATER_DELAY
        val by = stirredAt(block, now - delay)
            ?: if (fluid == Material.LAVA) stirredAt(block, now - delay * LAVA_SPREAD_SLOWDOWN) else null
        if (by != null) stirs.put(cell(block), Stir(by, now))
        return by
    }

    private fun stirredAt(block: Block, tick: Long): UUID? {
        stirs[cell(block)]?.takeIf { it.tick == tick }?.let { return it.player }
        for (face in NEIGHBOURS) {
            stirs[cell(block.getRelative(face))]?.takeIf { it.tick == tick }?.let { return it.player }
        }
        return null
    }

    private fun cell(block: Block) = Cell(block.world.uid, block.x, block.y, block.z)
}
