package com.tracel.platform.paper.cartridges.cargo

import com.tracel.engine.model.world.block.BlockExtras
import org.bukkit.block.Banner
import org.bukkit.block.BlockState
import org.bukkit.block.Skull
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BannerMeta
import org.bukkit.inventory.meta.SkullMeta

/**
 * Banners.
 *
 * @see Banner
 * @see BannerMeta
 */
internal object BannerExtras {
    fun of(state: BlockState): BlockExtras? {
        if (state !is Banner) return null
        val carrier = ItemStack(PlacementItem.of(state))
        val meta = carrier.itemMeta as? BannerMeta ?: return null
        meta.patterns = state.patterns
        state.customName()?.let { meta.customName(it) }
        carrier.itemMeta = meta
        return BlockExtras.Opaque(carrier.serializeAsBytes())
    }
}

/**
 * Heads. Their item is a [SkullMeta], not a block-state carrier, so the generic path kept nothing
 * and a textured head came back as Steve.
 */
@Suppress("DEPRECATION")
internal object SkullExtras {
    fun of(state: BlockState): BlockExtras? {
        if (state !is Skull) return null
        val carrier = ItemStack(PlacementItem.of(state))
        val meta = carrier.itemMeta as? SkullMeta ?: return null
        meta.ownerProfile = state.ownerProfile
        meta.noteBlockSound = state.noteBlockSound
        carrier.itemMeta = meta
        return BlockExtras.Opaque(carrier.serializeAsBytes())
    }
}
