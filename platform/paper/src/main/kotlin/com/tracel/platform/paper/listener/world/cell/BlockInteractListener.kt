package com.tracel.platform.paper.listener.world.cell

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.engine.capture.Deed
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.paper.bukkit.bridge.block.mayHaveTile
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toHolderId
import com.tracel.platform.paper.bukkit.bridge.block.toShape
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.bukkit.ledger.cargoSlots
import com.tracel.platform.paper.bukkit.ledger.cargoTotals
import com.tracel.platform.paper.bukkit.ledger.container
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.cell.DragonEggCell
import com.tracel.platform.paper.listener.support.cell.TouchCell
import com.tracel.platform.paper.listener.support.drop.BlockRelease
import com.tracel.platform.paper.listener.support.flow.CREATIVE_SOURCE
import com.tracel.platform.paper.listener.support.flow.creativeGains
import com.tracel.platform.paper.util.concurrent.tickSet
import io.papermc.paper.block.TileStateInventoryHolder
import org.bukkit.GameMode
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
import org.bukkit.inventory.ItemStack
import java.util.*
import java.util.concurrent.ConcurrentHashMap

private const val PLACED_QUIET_TICKS = 20L

/**
 * Clicks that mutate block state without place / break / grow.
 */
class BlockInteractListener(capture: EventCapture, private val differ: SnapshotDiffer) : TracelListener(capture) {
    private val before = ConcurrentHashMap<UUID, Pair<Block, BlockShape>>()
    private val beforeEntity = ConcurrentHashMap<UUID, Pair<Block, BlockShape>>()
    private val discInHand = ConcurrentHashMap<UUID, ItemStack>()
    private val cargoScheduled = ConcurrentHashMap.newKeySet<String>()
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
            clicked,
            event.player.uniqueId
        )
        if (clicked != null && (clicked.blockData is Bed || clicked.type == Material.RESPAWN_ANCHOR)) {
            TouchCell.remember(event.player.uniqueId, clicked)
            (clicked.blockData as? Bed)?.let { bed ->
                val other =
                    if (bed.part == Bed.Part.FOOT) clicked.getRelative(bed.facing) else clicked.getRelative(bed.facing.oppositeFace)
                TouchCell.remember(event.player.uniqueId, other)
            }
        }
        if (event.action != Action.RIGHT_CLICK_BLOCK && event.action != Action.PHYSICAL) return
        val block = event.clickedBlock ?: return
        if (event.action == Action.RIGHT_CLICK_BLOCK && block.container() != null) return
        val held = event.item
        if (held != null && held.type.isRecord) {
            discInHand[event.player.uniqueId] = held.clone()
        }
        before[event.player.uniqueId] = block to block.toShape()
        if (event.action == Action.RIGHT_CLICK_BLOCK && block.mayHaveTile()) {
            block.cargoTotals()?.let { cargoBefore[event.player.uniqueId] = it }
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
            val holder = block.toHolderId()
            material.releasing(
                deed = Deed(CauseKind.PLAYER_ACTION, HolderId.Player(player.uniqueId), block.toBlockPos()),
                releases = listOf(
                    BlockRelease(
                        holder,
                        block.world,
                        block.x,
                        block.y,
                        block.z,
                        mapOf(ejected.toItemKey() to ejected.amount.toLong())
                    )
                ),
            )
            later(block.location) { differ.rebaseline(holder, emptyMap()) }
        } else if (cargo) {
            queueCargo(player, block, cargoBeforeClick)
        }
        val partner = (block.blockData as? Bisected)?.let { half ->
            block.getRelative(if (half.half == Bisected.Half.TOP) BlockFace.DOWN else BlockFace.UP)
        }?.takeIf { it.type == block.type && event.action == Action.RIGHT_CLICK_BLOCK }
        if (partner != null) {
            shape.reread(
                ActionKind.BLOCK_CHANGE,
                CauseKind.PLAYER_ACTION,
                HolderId.Player(player.uniqueId),
                listOf(partner)
            ) { it.before != it.after }
        }
        later(block.location) {
            if (snapshot != null) {
                if (block.toBlockPos() in placedBlocks) return@later
                val after = block.toShape()
                if (snapshot.second != after) {
                    shape.edit(
                        block = block,
                        before = snapshot.second,
                        after = after,
                        action = ActionKind.BLOCK_CHANGE,
                        cause = CauseKind.PLAYER_ACTION,
                        causedBy = HolderId.Player(
                            player.uniqueId
                        ),
                    )
                }
            }
        }
    }

    private fun totalsOf(
        block: Block,
        rememberedDisc: ItemStack?,
    ): Map<ItemKey, Long> {
        val held = runCatching { block.cargoTotals() }.getOrNull() ?: emptyMap()
        if (held.isNotEmpty()) return held
        if (rememberedDisc == null || !rememberedDisc.type.isRecord) return held
        val data = block.blockData as? Jukebox ?: return held
        if (!data.hasRecord()) return held
        val key = rememberedDisc.toItemKey()
        return mapOf(key to rememberedDisc.amount.toLong())
    }

    private fun queueCargo(player: Player, block: Block, before: Map<ItemKey, Long>?) {
        val key = "${player.uniqueId}:${block.world.uid}:${block.x},${block.y},${block.z}"
        if (!cargoScheduled.add(key)) return
        later(block.location, ticks = 2L) {
            cargoScheduled.remove(key)
            val holder = block.toHolderId()
            runCatching { block.cargoSlots() }.getOrNull()?.let { material.layouts.capture(holder, it) }
            val after = totalsOf(block, discInHand[player.uniqueId])
            val gained = before?.let { creativeGains(it, after) }.orEmpty()
            val creative = player.gameMode == GameMode.CREATIVE && gained.isNotEmpty()
            val causedBy = HolderId.Player(player.uniqueId)
            if (creative) {
                material.book(
                    deed = Deed(CauseKind.PLAYER_ACTION, causedBy, block.toBlockPos()),
                    flows = gained.map { [itemKey, qty] -> Flow(itemKey, Quantity(qty), CREATIVE_SOURCE, holder, FlowKind.MINT) },
                )
                differ.rebaseline(holder, after)
            }
            material.reads.reconcile(
                inventories = listOf(player.inventory),
                player = player,
                extra = if (creative) emptyMap() else mapOf(holder to after),
            )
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
        later(block.location) {
            val after = block.toShape()
            if (snapshot.second == after) return@later
            shape.edit(
                block = block,
                before = snapshot.second,
                after = after,
                action = ActionKind.BLOCK_CHANGE,
                cause = CauseKind.ENTITY_ACTION,
                causedBy = HolderId.Entity(entity.uniqueId),
            )
        }
    }
}
