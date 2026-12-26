package com.tracel.platform.paper.listener.material.recipe

import com.tracel.annotations.Observes
import com.tracel.engine.model.world.ActionKind
import com.tracel.platform.game.blame.Reason
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import org.bukkit.entity.Player
import org.bukkit.event.block.CauldronLevelChangeEvent

/**
 * Cauldron listener.
 *
 * Bottle fill and other actions with the hand.
 */
class CauldronListener(capture: EventCapture) : TracelListener(capture) {
    @Observes
    fun onLevelChange(event: CauldronLevelChangeEvent) {
        val player = event.entity as? Player
        shape.reread(Reason.of(ActionKind.BLOCK_CHANGE, player?.uniqueId), listOf(event.block))
        if (player == null) return
        material.reads.scheduleReconcile(player.pockets())
    }
}
