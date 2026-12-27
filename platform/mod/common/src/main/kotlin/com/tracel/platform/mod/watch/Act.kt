package com.tracel.platform.mod.watch

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.capture.blame.SignalCell
import com.tracel.platform.mod.server.ModTicks
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.state.BlockState
import java.util.function.Supplier

/**
 * Something the game is busy with. Whatever changes meanwhile is its doing.
 */
internal sealed class Act {
    /**
     * A player breaks the block [at].
     */
    class Breaking(val player: ServerPlayer, val at: BlockPos) : Act()

    /**
     * A player clicks with [stack] in the hand, on the block [at] that was [state],
     * or into the air.
     */
    class Using(
        val player: ServerPlayer,
        val stack: ItemStack,
        val at: BlockPos?,
        val state: BlockState?,
    ) : Act() {
        val item: Item get() = stack.item
    }

    /**
     * A player clicks [entity], or [hits] it.
     */
    class Touching(val player: ServerPlayer, val entity: Entity, val hits: Boolean) : Act()

    /**
     * An entity lives its life: a mob walks, an arrow flies, a player steps on something.
     */
    class Living(val entity: Entity) : Act()

    class Command(val run: CommandRun) : Act()

    /**
     * The block [at] has its turn. It was [state] then.
     */
    class BlockTurn(val at: BlockPos, val state: BlockState) : Act()

    class FluidTurn(val at: BlockPos) : Act()

    /**
     * An explosion [by] someone. One that breaks nothing but pushes buttons is [harmless].
     */
    class Blast(val by: HolderId?, val harmless: Boolean) : Act() {
        val millis: Long = System.currentTimeMillis()
    }

    class Piston(val signal: SignalCell.Mark?) : Act() {
        val by: HolderId? get() = signal?.by
    }

    class Dispensing(val by: HolderId) : Act()

    /**
     * The block [at] is torn down by the world.
     */
    class Destroying(val at: BlockPos) : Act()

    /**
     * A chest, a spawner or the like has its turn.
     */
    data object TileTurn : Act()

    /**
     * It rains or snows.
     */
    data object Weather : Act()

    /**
     * A block comes loose and starts to fall.
     */
    data object Loosening : Act()

    /**
     * A sponge soaks up the surrounding water.
     */
    data object Drinking : Act()

    /**
     * Bone meal at work.
     */
    data object Growing : Act()

    /**
     * A portal opens.
     */
    data object Opening : Act()

    /**
     * Blocks answer to a change beside them.
     */
    data object Answering : Act()

    /**
     * [mob] turns into another.
     */
    class Turning(val mob: Entity) : Act()

    /**
     * A new chunk settles. Not for history.
     */
    data object Settling : Act()
}

/**
 * What the game is busy with, the innermost first. Only its own thread asks and tells.
 */
internal object Acting {
    private var now: Frame? = null

    private class Frame(val act: Act, val outer: Frame?)

    /**
     * From the inside out.
     */
    val acts: Sequence<Act> get() = if (ModTicks.here) generateSequence(now) { it.outer }.map { it.act } else emptySequence()

    /**
     * What it is all about, leaving out blocks that only answer or drink.
     */
    val main: Act? get() = acts.firstOrNull { it !== Act.Answering && it !== Act.Drinking }

    /**
     * The player behind it, if they do it with their own hands.
     */
    val player: ServerPlayer?
        get() = acts.firstNotNullOfOrNull {
            when (it) {
                is Act.Breaking -> it.player
                is Act.Using -> it.player
                is Act.Touching -> it.player
                is Act.Living -> it.entity as? ServerPlayer
                else -> null
            }
        }

    /**
     * Until [work] is over, it is [act].
     */
    @JvmStatic
    fun <T> during(act: Act, work: Supplier<T>): T {
        if (!ModTicks.here) return work.get()
        val before = now
        now = Frame(act, before)
        try {
            return work.get()
        } finally {
            now = before
        }
    }

    @JvmStatic
    fun run(act: Act, work: Runnable) = during(act) { work.run() }
}
