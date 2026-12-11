package com.tracel.plugin.rollback

import com.tracel.engine.rollback.RollbackHost
import com.tracel.engine.rollback.result.report.SkippedStep
import com.tracel.engine.rollback.structure.StructureStep
import com.tracel.engine.rollback.structure.WorldRules
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.world.BlockPos
import com.tracel.model.world.block.BlockShape
import com.tracel.plugin.bukkit.rollback.material.item.WornStacks
import com.tracel.plugin.bukkit.rollback.structure.block.check.standsAlone
import com.tracel.plugin.bukkit.rollback.structure.apply.redstoneCells
import com.tracel.plugin.bukkit.world.VanillaWorldRules
import com.tracel.plugin.cartridges.cargo.containerBlockNamed
import com.tracel.plugin.cartridges.common.isAirLike
import com.tracel.plugin.listener.support.entity.LiveProjectile
import com.tracel.plugin.bukkit.world.structuralPartnerOf
import com.tracel.plugin.services.TracelServices
import com.tracel.plugin.services.monitoring.Telemetry
import java.util.UUID

/**
 * The game's side of the rollback core, the one thing it is given besides
 * its two halves.
 */
class TracelRollback(private val services: TracelServices) : RollbackHost {
    override val worldLog get() = services.storage.worldLog
    override val log get() = services.storage.log
    override val repo get() = services.storage.repo
    override val ledger get() = services.storage.ledger
    override val counters get() = services.storage.counters
    override val jobs get() = services.storage.jobs
    override val rolledBack get() = services.storage.rolledBack
    override val foreign get() = services.storage.foreign
    override val unit get() = services.storage.unit

    override val rollback get() = services.rollback
    override val undo get() = services.undo
    override val journal get() = services.undoJournal

    override val scope get() = services.scope
    override val worldQuery get() = services.restoring.worldQuery
    override val rules: WorldRules get() = VanillaWorldRules

    override fun isAirLike(shape: BlockShape): Boolean = shape.isAirLike

    override fun standsAlone(shape: BlockShape): Boolean = shape.standsAlone()

    override fun holdsItems(blockData: String): Boolean = containerBlockNamed(blockData)

    override fun wears(item: ItemKey): Boolean = WornStacks.wears(item)

    override fun partnerOf(at: BlockPos, shape: BlockShape): BlockPos? = structuralPartnerOf(at, shape)

    override fun redstoneCells(steps: Iterable<StructureStep>): Sequence<BlockPos> = steps.redstoneCells()

    override fun liveHolders(): Set<HolderId> = LiveProjectile.holders()

    override fun rememberHull(uuid: UUID, at: BlockPos) {
        services.listeners.whereabouts.remember(uuid, HolderId.Block(at.world, at.x, at.y, at.z))
    }

    override suspend fun <T> whileFrozen(holders: Collection<HolderId>, work: suspend () -> T): T =
        services.listeners.frozen.whileFrozen(holders, work)

    override suspend fun flushCapture(): Boolean = services.capturing.flushCapture()

    override fun leftUndone(skipped: List<SkippedStep>, failures: Map<HolderId, String>) =
        Telemetry.leftUndone(skipped, failures)
}
