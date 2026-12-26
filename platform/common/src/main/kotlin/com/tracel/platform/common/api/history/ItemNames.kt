package com.tracel.platform.common.api.history

import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.ledger.ItemForms
import com.tracel.engine.log.TransactionLog
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.namesMaterial
import com.tracel.platform.common.api.addon.AddonNames
import com.tracel.platform.common.api.addon.Extensions
import com.tracel.platform.common.server.game

/**
 * Names only item forms can tell, for lookups that ask by them.
 */
public class ItemNames(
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
    public suspend fun narrow(filter: LookupFilter): LookupFilter {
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
        val names = Extensions.live.names
        if (names.itemLenses.all.isEmpty() || !AddonNames.isCustom(name)) return emptySet()
        return names.itemsNamed(name, unit.reading { log.itemKeys() }) { hash -> itemForms.get(hash) }
    }

    private suspend fun named(wanted: String): List<ItemKey> =
        unit.reading { log.itemKeys() }.filter { key ->
            val hash = key.decoration ?: return@filter false
            val bytes = itemForms.get(hash) ?: return@filter false
            game.itemName(bytes)?.contains(wanted, ignoreCase = true) == true
        }
}
