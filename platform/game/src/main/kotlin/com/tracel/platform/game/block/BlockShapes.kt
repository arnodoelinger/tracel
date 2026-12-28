package com.tracel.platform.game.block

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockExtras
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.game.host
import com.tracel.platform.game.item.Form
import com.tracel.platform.game.item.toForm
import com.tracel.platform.game.tagOutput
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.ChiseledBookShelfBlock
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level
import java.util.logging.Logger

private val LOG = Logger.getLogger("com.tracel.BlockShapes")

// What lies inside is counted by the ledger, not drawn, bees leave a hive that breaks, and a song goes on by itself
private val CARGO = listOf("Items", "RecordItem", "ticks_since_song_started", "Book", "Page", "item", "bees")
private val OCCUPIED = ChiseledBookShelfBlock.SLOT_OCCUPIED_PROPERTIES + listOf(
    BlockStateProperties.HAS_RECORD,
    BlockStateProperties.HAS_BOOK,
    BlockStateProperties.HAS_BOTTLE_0,
    BlockStateProperties.HAS_BOTTLE_1,
    BlockStateProperties.HAS_BOTTLE_2,
)

/**
 * How blocks look to history: their state and what is written on them, without
 * what is inside.
 */
public object BlockShapes {
    private val forms: Cache<Form, ByteArray> = Caffeine.newBuilder().maximumSize(2_048).build()
    private val plain = ConcurrentHashMap<BlockState, BlockShape>()

    /**
     * [state] with what its block entity [tile] keeps.
     */
    public fun of(state: BlockState, tile: BlockEntity? = null): BlockShape {
        val shape = plain.computeIfAbsent(state) { BlockShape(BlockDataKey(BlockStateParser.serialize(emptied(it)))) }
        val extras = tile?.let(::extrasOf) ?: return shape
        return shape.copy(extras = extras)
    }

    /**
     * What stands [at] in [level] now.
     */
    public fun at(level: ServerLevel, at: BlockPos): BlockShape {
        val state = level.getBlockState(at)
        return of(state, if (state.hasBlockEntity()) level.getBlockEntity(at) else null)
    }

    // As an item that would place it, the way Paper keeps it
    @Suppress("DEPRECATION")
    private fun extrasOf(tile: BlockEntity): BlockExtras? = runCatching {
        if (tile is ChiseledBookShelfBlockEntity) return null
        val stack = ItemStack(tile.blockState.block.asItem().takeUnless { it === Items.AIR } ?: Items.STONE)
        val written = tagOutput(host.registries)
        tile.saveCustomOnly(written)
        tile.removeComponentsFromTag(written)
        CARGO.forEach(written::discard)
        BlockItem.setBlockEntityData(stack, tile.type, written)
        stack.applyComponents(tile.collectComponents())
        val _ = stack.remove(DataComponents.CONTAINER)
        val _ = stack.remove(DataComponents.BEES)
        if (stack.componentsPatch.isEmpty) null else BlockExtras.Opaque(forms.get(Form(stack.item, stack.componentsPatch)) { stack.toForm() })
    }.getOrElse {
        LOG.log(Level.FINE, "Could not read the block entity at ${tile.blockPos}. Kept its state only.", it)
        null
    }

    private fun emptied(state: BlockState): BlockState =
        OCCUPIED.fold(state) { kept, claim -> if (kept.hasProperty(claim)) kept.setValue(claim, false) else kept }
}
