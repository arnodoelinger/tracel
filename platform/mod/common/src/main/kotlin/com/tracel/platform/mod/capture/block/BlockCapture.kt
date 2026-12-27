package com.tracel.platform.mod.capture.block

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.ChunkCopy
import com.tracel.platform.common.capture.WorldCapture
import com.tracel.platform.common.capture.blame.CrackCell
import com.tracel.platform.common.capture.blame.FluidCell
import com.tracel.platform.common.capture.blame.SignalCell
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.game.blame.Reason
import com.tracel.platform.game.blame.presser
import com.tracel.platform.game.blame.signalChanged
import com.tracel.platform.game.block.BlockShapes
import com.tracel.platform.game.block.cracksUnderfoot
import com.tracel.platform.game.block.fluid
import com.tracel.platform.game.block.isPushed
import com.tracel.platform.game.block.isWired
import com.tracel.platform.game.cell
import com.tracel.platform.game.worldId
import com.tracel.platform.mod.watch.Act
import com.tracel.platform.mod.watch.Acting
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState

/**
 * Takes every change of a block to history, and keeps in mind who touched what
 * for the changes that follow.
 */
internal class BlockCapture(
    private val writes: WorldCapture,
    private val journal: Journal,
) {
    /**
     * The block [at] was [before], with [tile], and is [after].
     */
    fun changed(
        level: ServerLevel,
        at: BlockPos,
        before: BlockState,
        after: BlockState,
        tile: BlockEntity?,
    ) {
        if (writes.restoring) return
        val change = BlockChange(
            level = level,
            at = at.immutable(),
            before = before,
            after = after,
        )
        remember(change)
        follow(change)
        val awaited = journal.awaits(level, change.at)
        if (before.isPushed && !awaited || !writes.takesBlocks(level.worldId)) return
        val reason = if (awaited) null else BlockBlame.reasonOf(change)?.takeIf {
            it.cause != CauseKind.UNSEEN || writes.takesUnseen(level.worldId)
        }
        if (reason == null && !awaited) return
        journal.add(
            level = level,
            at = change.at,
            before = BlockShapes.of(before, tile),
            after = after,
            reason = reason,
        )
    }

    /**
     * Runs [work], which may change what is written on the block [at] or how it looks,
     * on account of player.
     */
    fun <T> writing(
        level: ServerLevel,
        at: BlockPos,
        reason: Reason,
        work: () -> T,
    ): T {
        val state = level.getBlockState(at)
        if (!state.hasBlockEntity() || writes.restoring || !writes.takesBlocks(level.worldId)) return work()
        val before = BlockShapes.at(level, at)
        val result = work()
        val after = level.getBlockState(at)
        // Everything else was seen changing
        if (after == state && BlockShapes.at(level, at) != before) journal.add(
            level = level,
            at = at,
            before = before,
            after = after,
            reason = reason,
        )
        return result
    }

    /**
     * An explosion takes [blocks] away.
     */
    fun cratered(level: ServerLevel, from: Place, blast: Act.Blast, blocks: List<BlockPos>) {
        if (blast.harmless || writes.restoring || !writes.takesBlocks(level.worldId)) return
        val broken = blocks.map(level::cell)
        // The torch on a broken wall and the sand above it go with the blast
        (blast.by as? HolderId.Player)?.let { TouchCell.rememberAll(it.uuid, broken, level.gameTime) }
        writes.burst(from, blast.millis)
        writes.emptyAround(level.worldId, blast.millis, broken) { x, z -> copyOf(level, x, z) }
    }

    /**
     * Hands everything to history.
     */
    fun flush() = journal.flush()

    private fun copyOf(level: ServerLevel, x: Int, z: Int): ChunkCopy? {
        val chunk = level.chunkSource.getChunkNow(x, z) ?: return null
        val sections = chunk.sections.map { if (it.hasOnlyAir()) null else it.states.copy() }
        val lowest = chunk.minSectionY
        return ChunkCopy { cellX, y, cellZ ->
            sections.getOrNull((y shr 4) - lowest)?.get(cellX, y and 15, cellZ)?.isAir != false
        }
    }

    private fun remember(change: BlockChange) {
        when (val act = Acting.main) {
            is Act.Breaking -> touched(act.player, change)
            is Act.Using -> touched(act.player, change)
            is Act.Living -> {
                if (Acting.acts.first() !== Act.Answering) act.entity.presser?.let { pressed(change, it) }
                val entity = act.entity
                val shooter = (entity as? Projectile)?.owner
                val by = when (val who = shooter ?: entity) {
                    is ServerPlayer -> HolderId.Player(who.uuid)
                    is LivingEntity -> HolderId.Entity(who.uuid)
                    else -> return
                }
                if (change.before.cracksUnderfoot) CrackCell.cracked(change.spot, by)
            }
            else -> Unit
        }
    }

    private fun touched(player: ServerPlayer, change: BlockChange) {
        // What only answers was not touched
        if (Acting.acts.first() === Act.Answering) return
        pressed(change, HolderId.Player(player.uuid))
        if (change.sameBlock && change.before.fluid == change.after.fluid) return
        TouchCell.remember(player.uuid, change.spot)
        val poured = change.after.fluid
        when {
            poured != null && poured != change.before.fluid || poured != null && change.gone ->
                FluidCell.poured(player.uuid, change.spot, poured)
            poured == null && change.before.fluid != null && change.gone -> FluidCell.taken(player.uuid, change.spot)
            else -> FluidCell.stirred(player.uuid, change.spot)
        }
    }

    private fun follow(change: BlockChange) {
        val signal = Acting.acts.firstNotNullOfOrNull { it as? Act.Piston }?.signal
        when {
            signal != null -> SignalCell.passed(change.spot.at, signal)
            change.sameBlock && change.after.isWired -> change.level.signalChanged(change.at, change.after)
        }
    }

    // A lever pulled, a plate stepped on, a redstone torch placed, a wire cut
    private fun pressed(change: BlockChange, by: HolderId) {
        if (change.after.isWired || change.before.isWired) SignalCell.pressed(change.spot.at, by)
    }
}
