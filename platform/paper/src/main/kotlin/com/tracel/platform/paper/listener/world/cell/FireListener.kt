package com.tracel.platform.paper.listener.world.cell

import com.tracel.annotations.Observes
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.platform.common.capture.AIR
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.game.blame.Reason
import com.tracel.platform.game.blame.attackerOf
import com.tracel.platform.game.blame.burned
import com.tracel.platform.game.blame.catches
import com.tracel.platform.game.blame.changedBy
import com.tracel.platform.game.blame.litByLava
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.block.around
import com.tracel.platform.paper.capture.block.spot
import com.tracel.platform.paper.capture.block.toBlockPos
import com.tracel.platform.paper.capture.block.toShape
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.recentExplosionNear
import com.tracel.platform.paper.server.at
import com.tracel.platform.paper.server.handle
import org.bukkit.Tag
import org.bukkit.entity.Player
import org.bukkit.event.block.*
import java.util.*

/**
 * Fire: who lit it, and what it takes.
 */
internal class FireListener(capture: EventCapture, private val triggers: RedstoneTrigger) : TracelListener(capture) {
    @Observes
    fun onBurn(event: BlockBurnEvent) =
        shape.removed(event.block, event.block.spot().burned(event.ignitingBlock?.toBlockPos()))

    @Observes
    fun onSpread(event: BlockSpreadEvent) {
        if (Tag.FIRE.isTagged(event.newState.type)) shape.edit(
            block = event.block,
            reason = event.block.spot().burned(event.source.toBlockPos()).copy(action = ActionKind.BLOCK_PLACE),
            after = event.newState.toShape(),
            before = AIR,
        )
    }

    @Observes
    fun onIgnite(event: BlockIgniteEvent) {
        val block = event.block
        val source = event.ignitingBlock
        val spreads = event.cause == BlockIgniteEvent.IgniteCause.SPREAD
        val reason = reasonOf(event)
        block.spot().catches(reason)
        // The spread that follows is logged on its own
        if (spreads && source?.type?.let(Tag.FIRE::isTagged) == true) return
        // Neighbor air -> fire at a lower seq than the break restored to air; delay
        if (reason.cause == CauseKind.EXPLOSION) shape.reread(reason, listOf(block), delayTicks = 2L)
        else shape.reread(reason, listOf(block) + block.around)
    }

    private fun reasonOf(event: BlockIgniteEvent): Reason {
        val spot = event.block.spot()
        val source = event.ignitingBlock
        val igniter = event.ignitingEntity?.handle
        val player = event.player
        return when (event.cause) {
            BlockIgniteEvent.IgniteCause.SPREAD -> spot.burned(source?.toBlockPos()).copy(action = ActionKind.BLOCK_PLACE)
            BlockIgniteEvent.IgniteCause.LAVA -> if (source != null) spot.litByLava(source.spot()) else lit(CauseKind.FIRE)
            BlockIgniteEvent.IgniteCause.FIREBALL,
            BlockIgniteEvent.IgniteCause.EXPLOSION,
            BlockIgniteEvent.IgniteCause.ENDER_CRYSTAL,
                -> lit(
                cause = CauseKind.EXPLOSION,
                by = player?.let { HolderId.Player(it.uniqueId) } ?: igniter?.let(triggers::attackerOf)
                    ?: triggers.recentExplosionNear(event.block.location),
            )

            else -> when {
                player != null -> Reason.byPlayer(player.uniqueId, ActionKind.BLOCK_PLACE)
                igniter != null -> changedBy(igniter, lit = true)
                event.cause == BlockIgniteEvent.IgniteCause.LIGHTNING -> lit(CauseKind.LIGHTNING)
                else -> lit(CauseKind.NATURAL)
            }
        }
    }

    private fun lit(cause: CauseKind, by: HolderId? = null) = Reason(ActionKind.BLOCK_PLACE, cause, by)
}
