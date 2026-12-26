package com.tracel.platform.game.item

import com.mojang.serialization.Dynamic
import com.tracel.engine.model.item.ContentHash
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.material.PendingItemForms
import com.tracel.platform.game.host
import net.minecraft.SharedConstants
import net.minecraft.core.component.DataComponentPatch
import net.minecraft.core.component.DataComponentType
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtAccounter
import net.minecraft.nbt.NbtIo
import net.minecraft.nbt.NbtOps
import net.minecraft.nbt.NbtUtils
import net.minecraft.resources.Identifier
import net.minecraft.util.datafix.DataFixers
import net.minecraft.util.datafix.fixes.References
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.*
import java.util.concurrent.ConcurrentHashMap

private val Item.plainKey: ItemKey get() = PLAIN.computeIfAbsent(this) { ItemKey(it.material) }
private val PLAIN = ConcurrentHashMap<Item, ItemKey>()
private val KEYS = PendingItemForms.keysOf<Form>()

internal data class Form(val item: Item, val components: DataComponentPatch)

/**
 * How the ledger calls this item. The game's own are as on `Paper`: `OAK_PLANKS`.
 */
public val Item.material: String
    get() {
        val id = BuiltInRegistries.ITEM.getKey(this)
        return if (id.namespace == Identifier.DEFAULT_NAMESPACE) id.path.uppercase() else id.toString()
    }

/**
 * Key this stack under in the ledger.
 */
public fun ItemStack.toItemKey(): ItemKey {
    if (componentsPatch.isEmpty) return item.plainKey
    val one = copyWithCount(1)
    if (one.isDamaged) one.damageValue = 0
    // What is inside is counted on its own
    for (inside in listOf(DataComponents.BUNDLE_CONTENTS, DataComponents.CHARGED_PROJECTILES)) {
        if (one.has(inside)) one.reset(inside)
    }
    if (one.componentsPatch.isEmpty) return item.plainKey
    return KEYS.get(Form(item, one.componentsPatch)) {
        val form = one.toForm()
        val hash = ContentHash(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(form)))
        PendingItemForms.remember(hash, form)
        ItemKey(item.material, hash)
    }
}

/**
 * This stack as bytes, the way `Paper` writes them.
 */
public fun ItemStack.toForm(): ByteArray {
    val tag = ItemStack.CODEC.encodeStart(host.registries.createSerializationContext(NbtOps.INSTANCE), this).getOrThrow()
    val out = ByteArrayOutputStream()
    NbtIo.writeCompressed(NbtUtils.addCurrentDataVersion(tag as CompoundTag), out)
    return out.toByteArray()
}

/**
 * The stack kept as [form], brought up to this version of the game.
 */
public fun stackOf(form: ByteArray): ItemStack {
    val kept = NbtIo.readCompressed(ByteArrayInputStream(form), NbtAccounter.unlimitedHeap())
    val now = SharedConstants.getCurrentVersion().dataVersion().version()
    val tag = DataFixers.getDataFixer()
        .update(References.ITEM_STACK, Dynamic(NbtOps.INSTANCE, kept), NbtUtils.getDataVersion(kept, now), now)
        .value
    return ItemStack.CODEC.parse(host.registries.createSerializationContext(NbtOps.INSTANCE), tag).getOrThrow()
}

/**
 * The item the ledger calls [key], or `null` if this version of the game has none.
 */
public fun itemOf(key: ItemKey): Item? =
    Identifier.tryParse(key.material.lowercase())?.let { BuiltInRegistries.ITEM.getOptional(it).orElse(null) }

private fun <T : Any> ItemStack.reset(type: DataComponentType<T>) {
    val _ = set(type, prototype.get(type))
}
