package com.tracel.platform.paper.bukkit.bridge.block

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.orLog
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockExtras
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.paper.bukkit.ledger.CargoClaims
import com.tracel.platform.paper.bukkit.ledger.CargoSnapshot
import com.tracel.platform.paper.bukkit.server.BlockEntityData
import com.tracel.platform.paper.cartridges.cargo.BannerExtras
import com.tracel.platform.paper.cartridges.cargo.BlockStateMetaExtras
import com.tracel.platform.paper.cartridges.cargo.ChiseledBookshelfCapture
import com.tracel.platform.paper.cartridges.cargo.DISABLED_SLOTS
import com.tracel.platform.paper.cartridges.cargo.NameableExtras
import com.tracel.platform.paper.cartridges.cargo.SkullExtras
import com.tracel.platform.paper.util.runtime.Tried
import com.tracel.platform.paper.util.runtime.Warnings
import org.bukkit.Material
import org.bukkit.Nameable
import org.bukkit.block.*
import org.bukkit.block.data.BlockData
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BannerMeta
import org.bukkit.inventory.meta.BlockStateMeta
import org.bukkit.inventory.meta.ItemMeta
import org.bukkit.inventory.meta.SkullMeta
import org.bukkit.persistence.PersistentDataType
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level
import java.util.logging.Logger

private val logger = Logger.getLogger("BlockShape")
private val hasBlockEntity = ConcurrentHashMap<Material, Boolean>()
private val rebuiltExtras: Cache<ByteBuffer, Rebuilt> = Caffeine.newBuilder().maximumSize(2_048).build()
private val seenTiles: Cache<SeenTile, BlockShape> = Caffeine.newBuilder().maximumSize(2_048).build()

private data class SeenTile(val data: BlockData, val saved: Any)

/**
 * World-log coordinate of this block.
 */
fun Block.toBlockPos(): BlockPos = BlockPos(WorldId(world.uid), x, y, z)

/**
 * World-log coordinate of this block state.
 */
fun BlockState.toBlockPos(): BlockPos = BlockPos(WorldId(world.uid), x, y, z)

/**
 * Pose for the world log: block data plus tile extras without cargo.
 */
fun Block.toShape(): BlockShape {
    if (!type.mayHaveBlockEntity(this)) return BlockShape(BlockDataKey(blockData.asString))
    return tileShape()
}

/**
 * Same as [Block.toShape], from an already-loaded state.
 */
fun BlockState.toShape(): BlockShape {
    if (this !is TileState) return BlockShape(BlockDataKey(blockData.asString))
    return captureShape(this)
}

/**
 * Caches the shape of this block, or captures it if it is a tile entity.
 */
fun Block.toShape(
    shapeCache: MutableMap<BlockData, BlockShape>
): BlockShape {
    if (type.mayHaveBlockEntity(this)) return tileShape()

    val data = blockData
    return shapeCache.computeIfAbsent(data) {
        BlockShape(BlockDataKey(it.asString))
    }
}

/**
 * @return whether this block has a tile entity.
 */
fun Block.mayHaveTile(): Boolean = type.mayHaveBlockEntity(this)

/**
 * Writes this shape onto [block]. Physics off unless asked.
 */
fun BlockShape.applyTo(block: Block, physics: Boolean = false) {
    val data = BlockDataCache.of(data) ?: run {
        Warnings.once(logger, "state:${data.value}") { "Unknown block state ${data.value}. Left alone." }
        return
    }
    block.setBlockData(data, physics)
    when (val extras = extras) {
        null -> Unit
        is BlockExtras.Opaque -> applyBlockEntityExtras(block, extras, physics, data)
    }
}

/**
 * Whether [block] of this material is a tile entity.
 */
internal fun Material.mayHaveBlockEntity(block: Block): Boolean =
    hasBlockEntity.getOrPut(this) { block.getState(false) is TileState }

/**
 * Tile extras with cargo stripped.
 */
internal fun captureShape(state: BlockState): BlockShape {
    if (ChiseledBookshelfCapture.skipTileExtras(state)) {
        return BlockShape(BlockDataKey(CargoClaims.cleared(state.blockData)))
    }
    val copy = if (state.isPlaced) state.copy() else state
    if (copy.isPlaced) {
        return BlockShape(BlockDataKey(CargoClaims.cleared(state.blockData)), NameableExtras.of(state))
    }
    CargoSnapshot.empty(copy)
    return BlockShape(
        BlockDataKey(CargoClaims.cleared(copy.blockData)),
        tileExtras(copy, state) ?: NameableExtras.of(state),
    )
}

private fun tileExtras(state: BlockState, live: BlockState = state): BlockExtras? = runCatching {
    BannerExtras.of(state) ?: SkullExtras.of(state) ?: BlockStateMetaExtras.of(state, live)
}.getOrElse {
    logger.log(Level.FINE, "Could not capture block entity at ${state.location} (${it.messageOrName()}). Kept its state only.", it)
    null
}

private fun Block.tileShape(): BlockShape {
    val saved = BlockEntityData.of(this) ?: return captureShape(getState(true))
    return seenTiles.get(SeenTile(blockData, saved)) { captureShape(getState(true)) }
}

private class Rebuilt(val meta: ItemMeta?) {
    val state = (meta as? BlockStateMeta)?.takeIf { it.hasBlockState() }?.blockState
}

private fun rebuilt(nbt: ByteArray): Rebuilt =
    rebuiltExtras.get(ByteBuffer.wrap(nbt)) { Rebuilt(ItemStack.deserializeBytes(nbt).itemMeta) }

@Suppress("DEPRECATION")
private fun applyBlockEntityExtras(
    block: Block,
    extras: BlockExtras.Opaque,
    physics: Boolean,
    data: BlockData,
) {
    runCatching {
        val rebuilt = rebuilt(extras.bytes)
        val meta = rebuilt.meta
        if (meta is BannerMeta) {
            val banner = block.getState(false) as? Banner ?: return
            banner.patterns = meta.patterns
            if (meta.hasCustomName()) banner.customName(meta.customName())
            banner.blockData = data
            banner.update(true, physics)
            return
        }
        if (meta is SkullMeta) {
            val skull = block.getState(false) as? Skull ?: return
            skull.ownerProfile = meta.ownerProfile
            skull.noteBlockSound = meta.noteBlockSound
            skull.blockData = data
            skull.update(true, physics)
            return
        }
        if (meta is BlockStateMeta && rebuilt.state != null) {
            val state = rebuilt.state.copy(block.location)
            state.blockData = data
            (state as? Nameable)?.let { named ->
                if (meta.hasCustomName()) named.customName(meta.customName())
            }
            val off = meta.persistentDataContainer.get(DISABLED_SLOTS, PersistentDataType.INTEGER_ARRAY)
            if (off != null) (state as? Crafter)?.let { crafter ->
                for (slot in off) runCatching {
                    crafter.setSlotDisabled(
                        slot,
                        true
                    )
                }.orLog(Tried.BLOCK)
            }
            state.update(true, physics)
            return
        }
        if (meta?.hasCustomName() == true) {
            val named = block.getState(false) as? Nameable ?: return
            named.customName(meta.customName())
            (named as BlockState).blockData = data
            (named as BlockState).update(true, physics)
        }
    }.onFailure {
        Warnings.once(
            logger,
            "extras:${block.type}",
        ) { "${block.type} restored without its block entity detail (${it.message})." }
    }
}
