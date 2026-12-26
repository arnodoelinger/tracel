package com.tracel.platform.paper.listener.material.machine

import com.tracel.annotations.Observes
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.items.MachineCapture
import com.tracel.platform.game.item.stock
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.block.container
import com.tracel.platform.paper.capture.block.toBlockPos
import com.tracel.platform.paper.capture.items.stock
import com.tracel.platform.paper.capture.items.toItemTotals
import com.tracel.platform.paper.listener.TracelListener
import org.bukkit.Bukkit
import org.bukkit.GameEvent
import org.bukkit.entity.CopperGolem
import org.bukkit.event.world.GenericGameEvent
import java.util.*

/**
 * Copper golems moving items in and out of chests.
 */
class CopperGolemListener(capture: EventCapture, private val machines: MachineCapture) : TracelListener(capture) {
    @Observes
    fun onGameEvent(event: GenericGameEvent) {
        if (restoring || event.event != GameEvent.CONTAINER_OPEN && event.event != GameEvent.CONTAINER_CLOSE) return
        val block = event.location.block
        if (block.container() == null) return
        val golem = event.entity as? CopperGolem
        if (event.event == GameEvent.CONTAINER_CLOSE) {
            machines.golemClosed(block.toBlockPos(), block.stock()) { (Bukkit.getEntity(it) as? CopperGolem)?.inHand() }
        } else if (golem != null) machines.golemOpened(
            golem = golem.uniqueId,
            at = block.toBlockPos(),
            chest = block.stock(),
            hand = golem.inHand(),
        )
    }

    private fun CopperGolem.inHand(): Map<ItemKey, Long> =
        listOfNotNull(runCatching { equipment.itemInMainHand }.getOrNull()).toItemTotals()
}
