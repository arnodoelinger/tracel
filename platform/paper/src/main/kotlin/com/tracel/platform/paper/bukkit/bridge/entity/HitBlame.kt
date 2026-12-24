package com.tracel.platform.paper.bukkit.bridge.entity

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.paper.bukkit.server.BlockClock
import org.bukkit.NamespacedKey
import org.bukkit.entity.Entity
import org.bukkit.entity.minecart.ExplosiveMinecart
import org.bukkit.persistence.PersistentDataType
import java.util.*

/**
 * Who last struck something that goes off, breaks or drops in one hit and names
 * nobody itself: an end crystal, a TNT minecart, an armor stand, a framed item.
 *
 * A hit counts for two ticks: the blow and the break are the same tick, and the row for the break
 * is written the tick after. A TNT minecart goes off at the end of its fuse, so its blow counts
 * for as long as the fuse burns. Counted in the world's own ticks, so a lagging server does not
 * stretch or squeeze it.
 */
internal object HitActor {
    private const val SETTLE_TICKS = 2L

    private class Hit(val entity: Entity, val by: HolderId, val projectile: Boolean, val tick: Long)

    private val hits: Cache<UUID, Hit> = Caffeine.newBuilder().maximumSize(16_384).build()

    fun hit(entity: Entity, by: HolderId, projectile: Boolean = false) {
        hits.put(entity.uniqueId, Hit(entity, by, projectile, BlockClock.now(entity.world)))
    }

    fun wasShot(entity: UUID): Boolean = live(entity)?.projectile == true

    fun of(entity: Entity): HolderId? = of(entity.uniqueId)

    fun of(entity: UUID): HolderId? = live(entity)?.by

    /**
     * [entity] is done with: nothing of it is left to blame.
     */
    fun forget(entity: UUID) = hits.invalidate(entity)

    private fun live(entity: UUID): Hit? {
        val hit = hits.getIfPresent(entity) ?: return null
        val settling = BlockClock.now(hit.entity.world) - hit.tick <= SETTLE_TICKS
        if (settling || (hit.entity as? ExplosiveMinecart)?.isIgnited == true) return hit
        hits.invalidate(entity)
        return null
    }

    /**
     * The player a built wither or its skull goes back to, from the mark its builder left on it.
     */
    fun builderOf(entity: Entity): HolderId? = runCatching {
        val key = NamespacedKey.fromString("tracel:made_by") ?: return@runCatching null
        entity.persistentDataContainer.get(key, PersistentDataType.STRING)?.let { HolderId.Player(UUID.fromString(it)) }
    }.getOrNull()
}
