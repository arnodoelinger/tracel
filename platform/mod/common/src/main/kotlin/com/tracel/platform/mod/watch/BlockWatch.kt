package com.tracel.platform.mod.watch

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.capture.blame.DispenseCell
import com.tracel.platform.common.capture.blame.DragonEggCell
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.SignalCell
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.game.blame.Reason
import com.tracel.platform.game.blame.pressed
import com.tracel.platform.game.blame.presser
import com.tracel.platform.game.blame.signalAt
import com.tracel.platform.game.blame.signalledBy
import com.tracel.platform.game.block.blastsWhenUsed
import com.tracel.platform.game.cell
import com.tracel.platform.game.origin
import com.tracel.platform.mod.capture.block.BlockCapture
import com.tracel.platform.mod.capture.block.blastOf
import com.tracel.platform.mod.server.block.BlockSpot
import net.minecraft.commands.CommandSourceStack
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.BlockEventData
import net.minecraft.world.level.Explosion
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.DispenserBlock
import net.minecraft.world.level.block.DragonEggBlock
import net.minecraft.world.level.block.piston.PistonBaseBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.phys.Vec3
import java.util.function.Supplier
//? if >=26.4 {
import net.minecraft.world.level.block.AbstractBedBlock as BedBlock
//?} else {
/*import net.minecraft.world.level.block.BedBlock
*///?}

/**
 * Where the mixins report to: what the game is busy with, and what changes meanwhile.
 *
 * Without [live] nothing is written.
 */
internal object BlockWatch {
    @Volatile
    var live: Watching? = null

    /**
     * What blocks go to, and who set off what.
     */
    class Watching(val blocks: BlockCapture, val triggers: RedstoneTrigger)

    /**
     * The block [at] in [chunk] was [before] and is [after].
     */
    @JvmStatic
    fun changed(chunk: LevelChunk, at: BlockPos, before: BlockState, after: BlockState) {
        val level = chunk.level as? ServerLevel ?: return
        if (!level.server.isSameThread) return
        val now = live ?: return
        now.blocks.changed(
            level = level,
            at = at,
            before = before,
            after = after,
            // The old one still stands
            tile = if (before.hasBlockEntity()) chunk.getBlockEntity(at) else null,
        )
    }

    /**
     * The tick is over.
     */
    @JvmStatic
    fun ticked() {
        live?.blocks?.flush()
    }

    /**
     * [player] clicks or hits the block [at] with [item].
     */
    @JvmStatic
    fun <T> using(player: ServerPlayer, item: ItemStack, at: BlockPos, work: Supplier<T>): T {
        val now = live ?: return work.get()
        val level = player.level()
        val state = level.getBlockState(at)
        if (state.block is DragonEggBlock) DragonEggCell.clicked(level.cell(at), player.uuid)
        if (state.blastsWhenUsed) {
            val by = HolderId.Player(player.uuid)
            val halves = if (state.block is BedBlock) listOf(at, at.relative(BedBlock.getConnectedDirection(state))) else listOf(at)
            for (half in halves) TouchCell.remember(player.uuid, BlockSpot(level, half))
            SignalCell.pressed(level.cell(at), by)
        }
        return Acting.during(Act.Using(player, item.copy(), at, state)) {
            now.blocks.writing(
                level = level,
                at = at,
                reason = Reason.byPlayer(player.uuid),
                work = work::get,
            )
        }
    }

    /**
     * [player] writes on the sign [at].
     */
    @JvmStatic
    fun signing(player: ServerPlayer, at: BlockPos, work: Runnable) {
        val now = live ?: return work.run()
        now.blocks.writing(
            level = player.level(),
            at = at,
            reason = Reason.byPlayer(player.uuid, ActionKind.SIGN_EDIT),
            work = work::run,
        )
    }

    /**
     * What [player] does by moving about, once it is on the thread of the game.
     */
    @JvmStatic
    fun moving(player: ServerPlayer, work: Runnable) =
        if (player.level().server.isSameThread) Acting.run(Act.Living(player), work) else work.run()

    @JvmStatic
    fun <T> exploding(explosion: Explosion, work: Supplier<T>): T {
        val now = live ?: return work.get()
        return Acting.during(now.triggers.blastOf(explosion), work)
    }

    /**
     * The [explosion] under way takes [blocks] away.
     */
    @JvmStatic
    fun cratered(explosion: Explosion, blocks: List<BlockPos>) {
        val blast = Acting.acts.firstNotNullOfOrNull { it as? Act.Blast } ?: return
        val level = explosion.level()
        val broken = blocks.filter { !level.getBlockState(it).isAir }.ifEmpty { return }
        live?.blocks?.cratered(level, level.origin(explosion.center()), blast, broken)
        CargoWatch.cratered(level, blast.by, blast.millis, broken)
    }

    /**
     * A block does what it was told to: a piston moves, a bell rings.
     */
    @JvmStatic
    fun <T> eventful(level: ServerLevel, event: BlockEventData, work: Supplier<T>): T {
        if (live == null || event.block() !is PistonBaseBlock) return work.get()
        return Acting.during(Act.Piston(level.signalAt(event.pos())), work)
    }

    /**
     * The sculk sensor [at] hears [entity].
     */
    @JvmStatic
    fun heard(entity: Entity?, level: Level, at: BlockPos) {
        if (live != null && level is ServerLevel) level.pressed(at, entity?.presser)
    }

    /**
     * The dispenser [at] goes off.
     */
    @JvmStatic
    fun dispensing(level: ServerLevel, state: BlockState, at: BlockPos, work: Runnable) {
        if (RollbackWatch.frozen(level, at)) return
        val now = live ?: return work.run()
        val cell = level.cell(at)
        val by = level.signalledBy(at, state) ?: HolderId.Block(cell)
        now.triggers.recordDispense(level.origin(Vec3.atCenterOf(at)), by)
        DispenseCell.fired(level.cell(at.relative(state.getValue(DispenserBlock.FACING))), by)
        Acting.run(Act.Dispensing(by), work)
    }

    /**
     * The block [at] comes loose and falls.
     */
    @JvmStatic
    fun falling(level: Level, at: BlockPos, state: BlockState, work: Supplier<FallingBlockEntity>): FallingBlockEntity {
        if (level !is ServerLevel || live == null) return work.get()
        return Acting.during(Act.Loosening) {
            val spot = BlockSpot(level, at.immutable(), state)
            // Its leaving is a change like any other, and says whose it is
            work.get().also { fallen -> TouchCell.touched(spot)?.let { TouchCell.dropped(fallen.uuid, it) } }
        }
    }

    /**
     * A command of [source] runs. One inside another is still the doing of the first.
     */
    @JvmStatic
    fun commanding(source: CommandSourceStack, work: Runnable) {
        if (live == null || !source.server.isSameThread) return work.run()
        val run = CommandRun.current ?: runOf(source)
        CommandRun.during(run) {
            Acting.run(Act.Command(run), work)
            GroundWatch.settle()
        }
    }

    /**
     * The command block or cart that [source] stands for runs its command.
     */
    @JvmStatic
    fun <T> machine(source: CommandSourceStack, work: Supplier<T>): T {
        if (live == null || CommandRun.current != null) return work.get()
        val by = source.entity?.let(::byEntity)
            ?: CommandRun.byBlock(source.level.cell(BlockPos.containing(source.position)))
        return CommandRun.during(by, work::get)
    }

    /**
     * A command changes only what the block [at] keeps.
     */
    @JvmStatic
    fun <T> rewriting(level: ServerLevel, at: BlockPos, work: Supplier<T>): T {
        val now = live ?: return work.get()
        (val who, val cause) = CommandRun.current ?: return work.get()
        return now.blocks.writing(
            level = level,
            at = at,
            reason = Reason(ActionKind.BLOCK_CHANGE, cause, who),
            work = work::get,
        )
    }

    private fun runOf(source: CommandSourceStack): CommandRun = source.entity?.let(::byEntity) ?: CommandRun.byNobody()

    private fun byEntity(entity: Entity) =
        if (entity is ServerPlayer) CommandRun.byPlayer(entity.uuid) else CommandRun.byEntity(entity.uuid)
}
