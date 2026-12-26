package com.tracel.platform.common.lookup.line

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.tracel.platform.common.server.game
import com.tracel.platform.common.util.text.titleWords
import com.tracel.platform.common.util.text.tr
import net.kyori.adventure.text.Component

/**
 * A block, item, or entity as the player's own client names it: e.g. `minecraft:oak_leaves` becomes
 * "Oak Leaves", in their language.
 */
internal object NamePresenter {
    private val items: Cache<String, Component> = Caffeine.newBuilder().maximumSize(16_384).build()
    private val entities: Cache<String, Component> = Caffeine.newBuilder().maximumSize(16_384).build()

    /**
     * A kind of item.
     */
    fun of(id: String): Component = named(id, entity = false)

    /**
     * A kind of entity.
     */
    fun entity(id: String): Component = named(id, entity = true)

    /**
     * A potion effect.
     */
    fun effect(id: String): Component = said(id) { game.effectTranslation(id.lowercase()) }

    /**
     * E.g. `minecraft:large_fern` -> `Large Fern`; what is left when the server cannot name it.
     */
    fun pretty(id: String): String {
        if (id == "EXPERIENCE") return "XP"
        return id.substringAfter(':').lowercase().titleWords('_')
    }

    private fun named(id: String, entity: Boolean): Component {
        return (if (entity) entities else items).get(id) { resolve(id, entity) }
    }

    private fun resolve(id: String, entity: Boolean): Component {
        if (id == "EXPERIENCE") return tr("lookup.experience")
        val bare = id.substringBefore('[')
        val key = bare.lowercase()
        return said(bare) {
            if (entity) game.entityTranslation(key) ?: game.itemTranslation(key)
            else game.itemTranslation(key) ?: game.entityTranslation(key)
        }
    }

    private fun said(id: String, translation: () -> String?): Component =
        runCatching(translation).getOrNull()?.let(Component::translatable) ?: Component.text(pretty(id))
}
