package com.tracel.platform.paper.listener.material.machine

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.engine.model.cause.CauseKind
import com.tracel.platform.common.capture.guard.FreezeGuard
import com.tracel.platform.common.capture.items.MachineCapture
import com.tracel.platform.game.item.cargo
import com.tracel.platform.game.item.stock
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.block.cargo
import com.tracel.platform.paper.capture.block.toBlockPos
import com.tracel.platform.paper.capture.block.toHolderId
import com.tracel.platform.paper.capture.items.stock
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.session.cancelIfFrozen
import org.bukkit.block.Block
import org.bukkit.event.Cancellable
import org.bukkit.event.block.BlockCookEvent
import org.bukkit.event.inventory.BrewEvent
import org.bukkit.event.inventory.BrewingStandFuelEvent
import org.bukkit.event.inventory.FurnaceBurnEvent

/**
 * Smelt event listener.
 */
class SmeltListener(
    capture: EventCapture,
    private val machines: MachineCapture,
    private val frozen: FreezeGuard,
) : TracelListener(capture) {
    @Observes(priority = Priority.HIGHEST)
    fun holdCookWhileRestoring(event: BlockCookEvent) = holdWhileRestoring(event.block, event)

    @Observes(priority = Priority.HIGHEST)
    fun holdBurnWhileRestoring(event: FurnaceBurnEvent) = holdWhileRestoring(event.block, event)

    @Observes(priority = Priority.HIGHEST)
    fun holdBrewWhileRestoring(event: BrewEvent) = holdWhileRestoring(event.block, event)

    @Observes
    fun onCook(event: BlockCookEvent) = afterTick(event.block, CauseKind.CRAFT)

    @Observes
    fun onBurn(event: FurnaceBurnEvent) = afterTick(event.block, CauseKind.NATURAL)

    @Observes
    fun onFuel(event: BrewingStandFuelEvent) = afterTick(event.block, CauseKind.NATURAL)

    @Observes
    fun onBrew(event: BrewEvent) = afterTick(event.block, CauseKind.CRAFT)

    private fun holdWhileRestoring(block: Block, event: Cancellable) {
        frozen.cancelIfFrozen(block.toHolderId(), event)
    }

    private fun afterTick(block: Block, cause: CauseKind) =
        machines.cooked(block.toBlockPos(), cause) { block.takeIf { it.cargo() != null }?.stock() }
}
