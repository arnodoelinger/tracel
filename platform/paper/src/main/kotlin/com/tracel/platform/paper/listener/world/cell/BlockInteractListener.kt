package com.tracel.platform.paper.listener.world.cell

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.capture.blame.DragonEggCell
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.capture.items.HandCapture
import com.tracel.platform.common.tick.tickSet
import com.tracel.platform.game.blame.Reason
import com.tracel.platform.game.blame.changedBy
import com.tracel.platform.game.item.cargo
import com.tracel.platform.game.item.stock
import com.tracel.platform.game.item.totals
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.block.cargo
import com.tracel.platform.paper.capture.block.container
import com.tracel.platform.paper.capture.block.mayHaveTile
import com.tracel.platform.paper.capture.block.spot
import com.tracel.platform.paper.capture.block.toBlockPos
import com.tracel.platform.paper.capture.block.toShape
import com.tracel.platform.paper.capture.items.stock
import com.tracel.platform.paper.capture.items.toItemKey
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.server.handle
import io.papermc.paper.block.TileStateInventoryHolder
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Campfire
import org.bukkit.block.Jukebox
import org.bukkit.block.data.Bisected
import org.bukkit.block.data.type.Bed
import org.bukkit.entity.Player
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityInteractEvent
import org.bukkit.event.player.PlayerInteractEvent
import java.util.*
import java.util.concurrent.ConcurrentHashMap

private const val PLACED_QUIET_TICKS = 20L

/**
 * Clicks that mutate block state without place / break / grow.
 */
class BlockInteractListener(capture: EventCapture, private val hands: HandCapture) : TracelListener(capture) {
    private val before = ConcurrentHashMap<UUID, Pair<Block, BlockShape>>()
    private val beforeEntity = ConcurrentHashMap<UUID, Pair<Block, BlockShape>>()
    private val cargoBefore = ConcurrentHashMap<UUID, Map<ItemKey, Long>>()
    private val placedBlocks = tickSet<BlockPos>(PLACED_QUIET_TICKS)

    @Observes(priority = Priority.MONITOR, ignoreCancelled = true)
    fun onPlace(event: BlockPlaceEvent) {
        before.remove(event.player.uniqueId)
        placedBlocks.add(event.block.toBlockPos())
        if (event is BlockMultiPlaceEvent) {
            for (state in event.replacedBlockStates) {
                placedBlocks.add(state.block.toBlockPos())
            }
        }
    }

    @Observes(priority = Priority.LOWEST, ignoreCancelled = false)
    fun beforeInteract(event: PlayerInteractEvent) {
        val clicked = event.clickedBlock
        if (clicked != null && clicked.type == Material.DRAGON_EGG) DragonEggCell.clicked(
            clicked.toBlockPos(),
            event.player.uniqueId
        )
        if (clicked != null && (clicked.blockData is Bed || clicked.type == Material.RESPAWN_ANCHOR)) {
            TouchCell.remember(event.player.uniqueId, clicked.spot())
            (clicked.blockData as? Bed)?.let { bed ->
                val other =
                    if (bed.part == Bed.Part.FOOT) clicked.getRelative(bed.facing) else clicked.getRelative(bed.facing.oppositeFace)
                TouchCell.remember(event.player.uniqueId, other.spot())
            }
        }
        if (event.action != Action.RIGHT_CLICK_BLOCK && event.action != Action.PHYSICAL) return
        val block = event.clickedBlock ?: return
        if (event.action == Action.RIGHT_CLICK_BLOCK && block.container() != null) return
        before[event.player.uniqueId] = block to block.toShape()
        if (event.action == Action.RIGHT_CLICK_BLOCK && block.mayHaveTile()) {
            block.cargo()?.stacks()?.totals()?.let { cargoBefore[event.player.uniqueId] = it }
        }
    }

    @Observes(ignoreCancelled = false)
    fun onInteract(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK && event.action != Action.PHYSICAL) return
        val block = event.clickedBlock ?: return
        if (event.action == Action.RIGHT_CLICK_BLOCK && block.container() != null) {
            before.remove(event.player.uniqueId)
            return
        }
        val player = event.player
        val snapshot = before.remove(player.uniqueId)
        val cargoBeforeClick = cargoBefore.remove(player.uniqueId)
        val state = block.getState(false)
        val cargo = event.action == Action.RIGHT_CLICK_BLOCK &&
                (state is TileStateInventoryHolder || state is Campfire)
        val ejected = (state as? Jukebox)?.takeIf { it.hasRecord() && event.item?.type?.isRecord != true }?.record
        if (event.action == Action.RIGHT_CLICK_BLOCK && ejected != null && !ejected.isEmpty) {
            hands.ejected(
                player = player.pockets(),
                stock = block.stock(),
                at = block.toBlockPos(),
                disc = mapOf(ejected.toItemKey() to ejected.amount.toLong()),
            )
        } else if (cargo) {
            hands.filling(
                player = player.pockets(),
                stock = block.stock(),
                at = block.toBlockPos(),
                before = cargoBeforeClick,
            )
        }
        val partner = (block.blockData as? Bisected)?.let { half ->
            block.getRelative(if (half.half == Bisected.Half.TOP) BlockFace.DOWN else BlockFace.UP)
        }?.takeIf { it.type == block.type && event.action == Action.RIGHT_CLICK_BLOCK }
        if (partner != null) {
            shape.reread(Reason.byPlayer(player.uniqueId), listOf(partner))
        }
        if (snapshot != null) later(block.location) {
            if (block.toBlockPos() !in placedBlocks) settled(block, snapshot.second, Reason.byPlayer(player.uniqueId))
        }
    }

    @Observes(priority = Priority.LOWEST, ignoreCancelled = false)
    fun beforeEntityInteract(event: EntityInteractEvent) {
        if (event.entity is Player) return
        beforeEntity[event.entity.uniqueId] = event.block to event.block.toShape()
    }

    @Observes(ignoreCancelled = false)
    fun onEntityInteract(event: EntityInteractEvent) {
        val entity = event.entity
        if (entity is Player) return
        val block = event.block
        val snapshot = beforeEntity.remove(entity.uniqueId) ?: return
        later(block.location) { settled(block, snapshot.second, changedBy(entity.handle)) }
    }

    private fun settled(block: Block, before: BlockShape, reason: Reason) = shape.edit(
        block = block,
        reason = reason,
        after = block.toShape(),
        before = before,
    )
}
