package com.tracel.platform.paper.listener.world.entity

import com.tracel.annotations.Observes
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.platform.common.capture.blame.DispenseCell
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.SignalCell
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.game.blame.Reason
import com.tracel.platform.game.blame.presser
import com.tracel.platform.game.blame.signalChanged
import com.tracel.platform.game.blame.signalledBy
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.server.at
import com.tracel.platform.paper.server.block.otherHalf
import com.tracel.platform.paper.server.block.spot
import com.tracel.platform.paper.server.block.toBlockPos
import com.tracel.platform.paper.server.handle
import io.papermc.paper.event.block.TargetHitEvent
import io.papermc.paper.event.player.PlayerLecternPageChangeEvent
import org.bukkit.Tag
import org.bukkit.block.Block
import org.bukkit.block.data.Powerable
import org.bukkit.block.data.type.Bed
import org.bukkit.block.data.type.Chest
import org.bukkit.block.data.type.RespawnAnchor
import org.bukkit.entity.Creeper
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.block.BlockReceiveGameEvent
import org.bukkit.event.block.BlockRedstoneEvent
import org.bukkit.event.block.TNTPrimeEvent
import org.bukkit.event.entity.EntityInteractEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent

/**
 * Redstone listener.
 *
 * Follows every signal from whoever pressed something, and records flint-and-steel
 * creeper ignition for the explosion.
 *
 * A bed or an anchor clicked in the wrong world goes off as a press does.
 */
class RedstoneListener(capture: EventCapture, private val redstoneTriggers: RedstoneTrigger) : TracelListener(capture) {
    @Observes
    fun onPlace(event: BlockPlaceEvent) {
        if (event is BlockMultiPlaceEvent) return
        if (event.block.handle.isSignalSource) press(event.block, event.player)
    }

    @Observes
    fun onBreak(event: BlockBreakEvent) {
        if (event.block.handle.isSignalSource) press(event.block, event.player)
    }

    @Observes
    fun onPlayerInteract(event: PlayerInteractEvent) {
        val block = event.clickedBlock ?: return
        val isPress = when (event.action) {
            Action.RIGHT_CLICK_BLOCK -> block.handle.isSignalSource ||
                    block.blockData.let { it is Powerable || it is Bed || it is RespawnAnchor }
            Action.PHYSICAL -> true
            else -> false
        }
        if (isPress) press(block, event.player)
    }

    @Observes
    fun onEntityInteract(event: EntityInteractEvent) = press(event.block, event.entity)

    @Observes
    fun onTargetHit(event: TargetHitEvent) {
        event.hitBlock?.let { press(it, event.entity) }
    }

    @Observes
    fun onSensor(event: BlockReceiveGameEvent) {
        event.entity?.let { press(event.block, it) }
    }

    @Observes
    fun onLectern(event: PlayerLecternPageChangeEvent) = press(event.lectern.block, event.player)

    @Observes
    fun onClose(event: InventoryCloseEvent) {
        val block = event.inventory.location?.block ?: return
        if (block.handle.isSignalSource) press(block, event.player)
    }

    @Observes
    fun onSignal(event: BlockRedstoneEvent) {
        val block = event.block
        if (event.oldCurrent != event.newCurrent) block.world.handle.signalChanged(block.at, block.handle)
    }

    @Observes
    fun onTntPrime(event: TNTPrimeEvent) {
        val block = event.block
        val at = block.toBlockPos()
        val shot = event.cause == TNTPrimeEvent.PrimeCause.DISPENSER
        val by = when (event.cause) {
            TNTPrimeEvent.PrimeCause.DISPENSER -> DispenseCell.at(at)
            TNTPrimeEvent.PrimeCause.REDSTONE -> block.world.handle.signalledBy(block.at, block.handle)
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

    private fun press(block: Block, by: Entity) {
        val presser = by.handle.presser ?: return
        SignalCell.pressed(block.toBlockPos(), presser)
        if (block.blockData is Chest) block.otherHalf()?.let { SignalCell.pressed(it.pos, presser) }
    }
}
