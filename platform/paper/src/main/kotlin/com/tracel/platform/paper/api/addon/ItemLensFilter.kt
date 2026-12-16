package com.tracel.platform.paper.api.addon

import org.bukkit.inventory.ItemStack
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import com.tracel.platform.paper.api.read.ChangeSearch
import com.tracel.model.item.namesMaterial
import com.tracel.model.item.ItemKey
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.platform.paper.services.TracelServices

/**
 * [filter] with what only item forms can tell turned into item keys: a custom item a lens names,
 * e.g., `itemsadder:ruby`, and the custom name `name:` asks for.
 *
 * Unchanged for game materials and no name.
 */
internal suspend fun TracelServices.withItemLens(filter: LookupFilter): LookupFilter {
    var keys = filter.itemKeys
    if (keys.isEmpty()) keys = filter.materials.flatMapTo(HashSet()) { lensed(it) }
    (filter.match as? ChangeSearch)?.name?.let { name ->
        keys = named(name).filterTo(HashSet()) { key ->
            filter.materials.isEmpty() || key in keys || filter.materials.any { key.material.namesMaterial(it) }
        }
    }
    val unwanted = filter.excludedMaterials.flatMapTo(HashSet()) { lensed(it) }
    if (keys == filter.itemKeys && unwanted.isEmpty()) return filter
    return filter.copy(itemKeys = keys, excludedItemKeys = unwanted)
}

private suspend fun TracelServices.lensed(name: String): Set<ItemKey> {
    val extensions = Extensions.live
    if (extensions.itemLenses.all.isEmpty() || !Extensions.isCustomName(name)) return emptySet()
    return extensions.itemKeysNamed(name, reading { storage.log.itemKeys() }) { hash -> storage.itemForms.get(hash) }
}

private suspend fun TracelServices.named(wanted: String): List<ItemKey> =
    reading { storage.log.itemKeys() }.filter { key ->
        val hash = key.decoration ?: return@filter false
        val bytes = storage.itemForms.get(hash) ?: return@filter false
        val name = runCatching { ItemStack.deserializeBytes(bytes).itemMeta?.displayName() }.getOrNull()
        name != null && PlainTextComponentSerializer.plainText().serialize(name).contains(wanted, ignoreCase = true)
    }
