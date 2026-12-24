package com.tracel.platform.paper.listener.session

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.rollback.structure.fluid.FluidFreeze
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.event.Cancellable
import org.bukkit.event.block.*

/**
 * Keeps fluids and fire out of the cells a running rollback or undo holds: no flow into, out of or inside them, nothing
 * formed, faded or burned there, no sponge drinking from them.
 */
class FluidFreezeListener(capture: EventCapture, private val fluidFreeze: FluidFreeze) : TracelListener(capture) {
    @Observes(priority = Priority.LOWEST)
    fun holdFlow(event: BlockFromToEvent) {
        if (event.block.type == Material.DRAGON_EGG) return
        if (held(event.block) || held(event.toBlock)) stop(event, event.block)
    }

    @Observes(priority = Priority.LOWEST)
    fun holdLevel(event: FluidLevelChangeEvent) {
        if (held(event.block)) stop(event, event.block)
    }

    @Observes(priority = Priority.LOWEST)
    fun holdForm(event: BlockFormEvent) {
        if (event is EntityBlockFormEvent) return
        if (held(event.block)) stop(event, event.block)
    }

    @Observes(priority = Priority.LOWEST)
    fun holdFade(event: BlockFadeEvent) {
        if (held(event.block)) stop(event, event.block)
    }

    // A fire asks again by itself, there is nothing to wake later

    @Observes(priority = Priority.LOWEST)
    fun holdBurn(event: BlockBurnEvent) {
        if (held(event.block)) event.isCancelled = true
    }

    @Observes(priority = Priority.LOWEST)
    fun holdSpread(event: BlockSpreadEvent) {
        if (held(event.block)) event.isCancelled = true
    }

    @Observes(priority = Priority.LOWEST)
    fun holdIgnite(event: BlockIgniteEvent) {
        val byWorld = event.cause == BlockIgniteEvent.IgniteCause.SPREAD || event.cause == BlockIgniteEvent.IgniteCause.LAVA
        if (byWorld && held(event.block)) event.isCancelled = true
    }

    @Observes(priority = Priority.LOWEST)
    fun holdSponge(event: SpongeAbsorbEvent) {
        if (held(event.block)) {
            event.isCancelled = true
            return
        }
        event.blocks.removeIf { held(it.block) }
        if (event.blocks.isEmpty()) event.isCancelled = true
    }

    private fun held(block: Block): Boolean =
        fluidFreeze.holds(WorldId(block.world.uid), block.x, block.y, block.z)

    private fun stop(event: Cancellable, moving: Block) {
        event.isCancelled = true
        fluidFreeze.stir(WorldId(moving.world.uid), moving.x, moving.y, moving.z)
    }
}
