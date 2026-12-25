package com.tracel.platform.common.capture.blame

import com.tracel.annotations.Unstable
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.tick.tickMap
import java.util.*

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
public object FluidCell {
    private val owners = tickMap<BlockPos, Owner>(OWN_KEEP_TICKS)
    private val stirs = tickMap<BlockPos, Stir>(STIR_KEEP_TICKS)

    // Memory hygiene only
    private const val OWN_KEEP_TICKS = 12_000L

    // TODO coral answers last, a hundred ticks at most; should be reviewed in future i think
    private const val STIR_KEEP_TICKS = 200L

    private const val WATER_DELAY = 5
    private const val LAVA_SPREAD_SLOWDOWN = 4
    private const val CORAL_DIES_FROM = 60L
    private const val CORAL_DIES_UNTIL = 99L

    private class Owner(val player: UUID, val fluid: Fluid)

    private class Stir(val player: UUID, val tick: Long)

    /**
     * [player] put [fluid] in here: a bucket emptied, ice broken, a waterlogged block taken.
     */
    public fun poured(player: UUID, spot: LiveSpot, fluid: Fluid) {
        owners.put(spot.at, Owner(player, fluid))
        stirred(player, spot)
    }

    /**
     * [player] changed this block now, and the surrounding fluid will answer.
     */
    public fun stirred(player: UUID, spot: LiveSpot) {
        stirs.put(spot.at, Stir(player, spot.now))
    }

    /**
     * [player] took the fluid out of here.
     */
    public fun taken(player: UUID, spot: LiveSpot) {
        owners.remove(spot.at)
        stirred(player, spot)
    }

    /**
     * Whose fluid is here, or is on its way in.
     */
    public fun ownerOf(spot: LiveSpot): UUID? {
        val owner = owners[spot.at] ?: return null
        val held = spot.fluid
        if (held == null || held == owner.fluid) return owner.player
        owners.remove(spot.at)
        return null
    }

    /**
     * Fluid flows [from] one block [to] another.
     */
    public fun flowed(from: LiveSpot, to: BlockPos): UUID? {
        val fluid = from.fluid
        val by = ownerOf(from) ?: fluid?.let { answer(from, it) }
        if (by != null && fluid != null) owners.put(to, Owner(by, fluid)) else owners.remove(to)
        return by
    }

    /**
     * The fluid here rose or fell: its owner's doing,
     * or the answer to whoever stirred it.
     */
    public fun levelChanged(spot: LiveSpot): UUID? {
        val fluid = spot.fluid ?: return ownerOf(spot)
        return ownerOf(spot) ?: answer(spot, fluid)
    }

    /**
     * Whose fluid met another here and set into stone: the one here
     * or one beside it.
     */
    public fun mixedBy(spot: LiveSpot): UUID? =
        ownerOf(spot) ?: spot.at.around.firstNotNullOfOrNull { ownerOf(spot.other(it)) }

    /**
     * Who dried out the coral here.
     */
    public fun driedBy(spot: LiveSpot): UUID? = spot.at.around.firstNotNullOfOrNull { beside ->
        stirs[beside]?.takeIf { spot.now - it.tick in CORAL_DIES_FROM..CORAL_DIES_UNTIL }?.player
    }

    private fun answer(spot: LiveSpot, fluid: Fluid): UUID? {
        val now = spot.now
        val delay = if (fluid == Fluid.LAVA) spot.lavaDelay else WATER_DELAY
        val by = stirredAt(spot.at, now - delay)
            ?: if (fluid == Fluid.LAVA) stirredAt(spot.at, now - delay * LAVA_SPREAD_SLOWDOWN) else null
        if (by != null) stirs.put(spot.at, Stir(by, now))
        return by
    }

    private fun stirredAt(at: BlockPos, tick: Long): UUID? {
        stirs[at]?.takeIf { it.tick == tick }?.let { return it.player }
        return at.around.firstNotNullOfOrNull { beside -> stirs[beside]?.takeIf { it.tick == tick }?.player }
    }
}
