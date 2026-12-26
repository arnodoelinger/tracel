package com.tracel.platform.paper.listener.world.entity

import com.tracel.annotations.Observes
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.platform.common.capture.blame.DispenseCell
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.game.blame.Reason
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.block.spot
import com.tracel.platform.paper.capture.block.toBlockPos
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.server.handle
import org.bukkit.Tag
import org.bukkit.block.data.type.Bed
import org.bukkit.block.data.type.RespawnAnchor
import org.bukkit.block.data.type.Switch
import org.bukkit.entity.Creeper
import org.bukkit.entity.Player
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.block.TNTPrimeEvent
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
class RedstoneListener(capture: EventCapture, private val redstoneTriggers: RedstoneTrigger) : TracelListener(capture) {
    @Observes
    fun onPlace(event: BlockPlaceEvent) {
        if (event is BlockMultiPlaceEvent) return
        if (!event.block.handle.isSignalSource) return
        val block = event.block
        redstoneTriggers.recordPress(block.toBlockPos(), HolderId.Player(event.player.uniqueId))
    }

    @Observes
    fun onPlayerInteract(event: PlayerInteractEvent) {
        val block = event.clickedBlock ?: return
        val isPress = when (event.action) {
            Action.RIGHT_CLICK_BLOCK -> block.blockData.let { it is Switch || it is Bed || it is RespawnAnchor }
            Action.PHYSICAL -> Tag.PRESSURE_PLATES.isTagged(block.type)
            else -> false
        }
        if (!isPress) return
        redstoneTriggers.recordPress(block.toBlockPos(), HolderId.Player(event.player.uniqueId))
    }

    @Observes
    fun onEntityInteract(event: EntityInteractEvent) {
        if (event.entity is Player) return
        if (!Tag.PRESSURE_PLATES.isTagged(event.block.type)) return
        val block = event.block
        redstoneTriggers.recordPress(block.toBlockPos(), HolderId.Entity(event.entity.uniqueId))
    }

    @Observes
    fun onTntPrime(event: TNTPrimeEvent) {
        val block = event.block
        val at = block.toBlockPos()
        val shot = event.cause == TNTPrimeEvent.PrimeCause.DISPENSER
        val by = when (event.cause) {
            TNTPrimeEvent.PrimeCause.DISPENSER -> DispenseCell.at(at)
            TNTPrimeEvent.PrimeCause.REDSTONE -> redstoneTriggers.recentPressNear(at) ?: redstoneTriggers.pressedNow(at)
                ?: TouchCell.sameTick(block.spot())?.let(HolderId::Player)

            else -> (event.primingEntity as? Player)?.uniqueId?.let(HolderId::Player)
        }
        if (by is HolderId.Player) TouchCell.remember(by.uuid, block.spot())
        val lit = Reason.of(ActionKind.BLOCK_CHANGE, by)
        // Event of its own
        if (shot || event.cause == TNTPrimeEvent.PrimeCause.REDSTONE) {
            shape.removed(block, if (shot) lit.copy(cause = CauseKind.DISPENSER) else lit)
        }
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
        if (!Tag.ITEMS_CREEPER_IGNITERS.isTagged(item.type)) return
        redstoneTriggers.recordCreeperIgnition(creeper.uniqueId, HolderId.Player(event.player.uniqueId))
    }
}
