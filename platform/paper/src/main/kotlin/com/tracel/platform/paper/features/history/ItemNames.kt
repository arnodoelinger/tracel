package com.tracel.platform.paper.features.history

import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.ledger.ItemForms
import com.tracel.engine.log.TransactionLog
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.namesMaterial
import com.tracel.platform.paper.features.addon.Extensions
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.inventory.ItemStack

/**
 * Names only item forms can tell, for lookups that ask by them.
 */
internal class ItemNames(
    private val unit: UnitOfWork,
    private val log: TransactionLog,
    private val itemForms: ItemForms,
) {
    /**
     * [filter] with what only item forms can tell turned into item keys: a custom item a lens names,
     * e.g., `itemsadder:ruby`, and the custom name `name:` asks for.
     *
     * Unchanged for game materials and no name.
     */
    suspend fun narrow(filter: LookupFilter): LookupFilter {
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

    private suspend fun lensed(name: String): Set<ItemKey> {
        val extensions = Extensions.live
        if (extensions.itemLenses.all.isEmpty() || !Extensions.isCustomName(name)) return emptySet()
        return extensions.itemKeysNamed(name, unit.reading { log.itemKeys() }) { hash -> itemForms.get(hash) }
    }

    private suspend fun named(wanted: String): List<ItemKey> =
        unit.reading { log.itemKeys() }.filter { key ->
            val hash = key.decoration ?: return@filter false
            val bytes = itemForms.get(hash) ?: return@filter false
            val name = runCatching { ItemStack.deserializeBytes(bytes).itemMeta?.displayName() }.getOrNull()
            name != null && PlainTextComponentSerializer.plainText().serialize(name).contains(wanted, ignoreCase = true)
        }
}
