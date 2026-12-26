package com.tracel.platform.common.api.addon

import com.tracel.api.addon.BlockLens
import com.tracel.api.addon.ItemLens
import com.tracel.api.world.NamespacedName
import com.tracel.engine.model.item.ContentHash
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.server.game
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Logger

private const val MAX_CACHED_NAMES = 4_096

/**
 * What the lenses of addons call blocks and items.
 */
public class AddonNames(private val logger: Logger) {
    private val blocks = ConcurrentHashMap<String, Optional<String>>()
    private val items = ConcurrentHashMap<ContentHash, Optional<String>>()

    internal val blockLenses = Rack<BlockLens> { blocks.clear() }
    internal val itemLenses = Rack<ItemLens> { items.clear() }

    /**
     * What a lens calls block [data], or `null` for a plain block.
     */
    public fun block(data: String): String? {
        if (blockLenses.all.isEmpty()) return null
        if (blocks.size > MAX_CACHED_NAMES) blocks.clear()
        return blocks.getOrPut(data) {
            val named = blockLenses.all.firstNotNullOfOrNull { logger.asking("lens") { it.name(data) } }
            Optional.ofNullable(named?.toString())
        }.orElse(null)
    }

    /**
     * What custom block [name] is made of, as block data, or `null` when no lens knows it.
     */
    public fun blockData(name: String): String? {
        val wanted = NamespacedName.parse(name.lowercase()) ?: return null
        return blockLenses.all.firstNotNullOfOrNull { lens -> logger.asking("lens") { lens.state(wanted) } }
    }

    /**
     * What a lens calls items of [key], once [learn] has read it;
     * `null` for plain or not yet read.
     */
    public fun item(key: ItemKey): String? = key.decoration?.let { items[it] }?.orElse(null)

    /**
     * Reads the stored forms of [keys] it has not named yet and asks the item
     * lenses about them, so [item] can answer without waiting.
     *
     * Forms come from [form]; one that is gone or does not decode names nothing.
     */
    public suspend fun learn(keys: Collection<ItemKey>, form: suspend (ContentHash) -> ByteArray?) {
        val lenses = itemLenses.all
        if (lenses.isEmpty()) return
        if (items.size > MAX_CACHED_NAMES) items.clear()
        for (key in keys) {
            val hash = key.decoration ?: continue
            if (items.containsKey(hash)) continue
            val item = form(hash)?.let(game::item)
            val named = item?.let { found -> lenses.firstNotNullOfOrNull { logger.asking("item lens") { it.name(found) } } }
            items[hash] = Optional.ofNullable(named?.toString())
        }
    }

    /**
     * Of [known], the keys a lens calls [name]: renamed, enchanted or not.
     */
    public suspend fun itemsNamed(
        name: String,
        known: List<ItemKey>,
        form: suspend (ContentHash) -> ByteArray?,
    ): Set<ItemKey> {
        val decorated = known.filter { it.decoration != null }
        learn(decorated, form)
        return decorated.filterTo(HashSet()) { item(it).equals(name, ignoreCase = true) }
    }

    companion {
        public fun isCustom(name: String): Boolean {
            val namespace = name.substringBefore(':', "")
            return namespace.isNotEmpty() && namespace != "minecraft"
        }
    }
}
