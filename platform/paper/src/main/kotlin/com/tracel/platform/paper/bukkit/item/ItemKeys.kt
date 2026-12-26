package com.tracel.platform.paper.bukkit.item

import com.tracel.engine.model.item.ContentHash
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.material.PendingItemForms
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BundleMeta
import org.bukkit.inventory.meta.CrossbowMeta
import org.bukkit.inventory.meta.Damageable
import java.security.MessageDigest
import java.util.*
import java.util.concurrent.ConcurrentHashMap

private val PLAIN_BYTES = ConcurrentHashMap<Material, ByteArray>()
private val NOT_AN_ITEM = ByteArray(0)
private val KEYS = PendingItemForms.keysOf<ItemStack>()
private val HEX = HexFormat.of()

/**
 * Key this stack under in the ledger.
 */
fun ItemStack.toItemKey(): ItemKey {
    if (!hasItemMeta()) return ItemKey(type.name)

    val normalized = clone().apply { amount = 1 }

    val meta = normalized.itemMeta
    var stripped = false
    if (meta is Damageable && meta.hasDamage()) {
        meta.damage = 0
        stripped = true
    }
    if (meta is BundleMeta && meta.hasItems()) {
        meta.setItems(null)
        stripped = true
    }
    if (meta is CrossbowMeta && meta.hasChargedProjectiles()) {
        meta.setChargedProjectiles(null)
        stripped = true
    }
    if (stripped) normalized.itemMeta = meta
    return KEYS.get(normalized) {
        val bytes = normalized.serializeAsBytes()
        if (bytes.contentEquals(plainBytesOf(type))) {
            ItemKey(type.name)
        } else {
            val hash = ContentHash(HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)))
            PendingItemForms.remember(hash, bytes)
            ItemKey(type.name, hash)
        }
    }
}

private fun plainBytesOf(material: Material): ByteArray? =
    PLAIN_BYTES.computeIfAbsent(material) {
        runCatching { ItemStack(it, 1).serializeAsBytes() }.getOrDefault(NOT_AN_ITEM)
    }.takeIf { it !== NOT_AN_ITEM }
