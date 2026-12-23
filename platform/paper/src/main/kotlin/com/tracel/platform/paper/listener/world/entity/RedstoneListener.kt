package com.tracel.platform.paper.listener.world.entity

import com.tracel.annotations.Observes
import com.tracel.annotations.Unstable
import com.tracel.model.holder.HolderId
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.redstone.RedstoneTrigger
import com.tracel.platform.paper.cartridges.mechanics.blastsWhenUsed
import com.tracel.platform.paper.cartridges.mechanics.canPrimeTnt
import com.tracel.platform.paper.cartridges.mechanics.isButtonOrLever
import com.tracel.platform.paper.cartridges.mechanics.isPressurePlate
import com.tracel.platform.paper.bukkit.item.ignitesCreepers
import org.bukkit.entity.Creeper
import org.bukkit.entity.Player
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityInteractEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent

/**
 * Redstone listener.
 *
 * Records press and flint-and-steel creeper ignition for TNT / creeper explosion
 * attribution too.
 *
 * A bed or an anchor clicked in the wrong world goes off as a press does.
 */
@Unstable
class RedstoneListener(capture: EventCapture, private val redstoneTriggers: RedstoneTrigger) : TracelListener(capture) {
    @Observes
    fun onPlace(event: BlockPlaceEvent) {
        if (event is BlockMultiPlaceEvent) return
        if (!event.block.type.canPrimeTnt()) return
        val block = event.block
        redstoneTriggers.recordPress(
            block.world, block.x, block.y, block.z,
            HolderId.Player(event.player.uniqueId),
        )
    }

    @Observes
    fun onPlayerInteract(event: PlayerInteractEvent) {
        val block = event.clickedBlock ?: return
        val isPress = when (event.action) {
            Action.RIGHT_CLICK_BLOCK -> block.type.isButtonOrLever() || block.type.blastsWhenUsed()
            Action.PHYSICAL -> block.type.isPressurePlate()
            else -> false
        }
        if (!isPress) return
        redstoneTriggers.recordPress(
            block.world,
            block.x,
            block.y,
            block.z,
            HolderId.Player(event.player.uniqueId)
        )
    }

    @Observes
    fun onEntityInteract(event: EntityInteractEvent) {
        if (event.entity is Player) return
        if (!event.block.type.isPressurePlate()) return
        val block = event.block
        redstoneTriggers.recordPress(
            block.world,
            block.x,
            block.y,
            block.z,
            HolderId.Entity(event.entity.uniqueId)
        )
    }

    /**
     * ⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
     * ⠀⠀⠀⠀⣿⣿⣿⣿⣿⣿⣿⡇⠀⠀⠀⠀⠀⠀⢸⣿⣿⣿⣿⣿⣿⣿⠀⠀⠀⠀
     * ⠀⠀⠀⠀⣿⣿⣿⣿⣿⣿⣿⡇⠀⠀⠀⠀⠀⠀⢸⣿⣿⣿⣿⣿⣿⣿⠀⠀⠀⠀
     * ⠀⠀⠀⠀⣿⣿⣿⣿⣿⣿⣿⡇⠀⠀⠀⠀⠀⠀⢸⣿⣿⣿⣿⣿⣿⣿⠀⠀⠀⠀
     * ⠀⠀⠀⠀⣿⣿⣿⣿⣿⣿⣿⡇⠀⠀⠀⠀⠀⠀⢸⣿⣿⣿⣿⣿⣿⣿⠀⠀⠀⠀
     * ⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⢸⣿⣿⣿⣿⣿⣿⡇⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
     * ⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⢸⣿⣿⣿⣿⣿⣿⡇⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
     * ⠀⠀⠀⠀⠀⠀⠀⢸⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⡇⠀⠀⠀⠀⠀⠀⠀
     * ⠀⠀⠀⠀⠀⠀⠀⢸⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⡇⠀⠀⠀⠀⠀⠀⠀
     * ⠀⠀⠀⠀⠀⠀⠀⢸⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⡇⠀⠀⠀⠀⠀⠀⠀
     * ⠀⠀⠀⠀⠀⠀⠀⢸⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⣿⡇⠀⠀⠀⠀⠀⠀⠀
     * ⠀⠀⠀⠀⠀⠀⠀⢸⣿⣿⣿⡇⠀⠀⠀⠀⠀⠀⢸⣿⣿⣿⡇⠀⠀⠀⠀⠀⠀⠀
     * ⠀⠀⠀⠀⠀⠀⠀⢸⣿⣿⣿⡇⠀⠀⠀⠀⠀⠀⢸⣿⣿⣿⡇⠀⠀
     */
    @Observes
    fun onPlayerInteractEntity(event: PlayerInteractEntityEvent) {
        val creeper = event.rightClicked as? Creeper ?: return
        val item = event.player.inventory.getItem(event.hand)
        if (!item.type.ignitesCreepers()) return
        redstoneTriggers.recordCreeperIgnition(creeper.uniqueId, HolderId.Player(event.player.uniqueId))
    }
}
