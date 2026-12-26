package com.tracel.platform.common.capture.blame

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.tracel.engine.model.holder.HolderId
import java.util.*

/**
 * Something alive in the world that can be hit.
 */
public interface Struck {
    public val uuid: UUID

    /**
     * The tick its world is in.
     */
    public val now: Long

    /**
     * Whether its fuse is burning.
     */
    public val fused: Boolean
}

/**
 * Who last struck something that goes off, breaks or drops in one hit and names
 * nobody itself: an end crystal, a TNT minecart, an armor stand, a framed item.
 *
 * A hit counts for two ticks: the blow and the break are the same tick, and the row for the break
 * is written the tick after. A TNT minecart goes off at the end of its fuse, so its blow counts
 * for as long as the fuse burns. Counted in the world's own ticks, so a lagging server does not
 * stretch or squeeze it.
 */
public object HitActor {
    private val hits: Cache<UUID, Hit> = Caffeine.newBuilder().maximumSize(16_384).build()

    private const val SETTLE_TICKS = 2L

    private class Hit(val struck: Struck, val by: HolderId, val projectile: Boolean, val tick: Long)

    public fun hit(struck: Struck, by: HolderId, projectile: Boolean = false) {
        hits.put(struck.uuid, Hit(struck, by, projectile, struck.now))
    }

    public fun wasShot(entity: UUID): Boolean = live(entity)?.projectile == true

    public fun of(entity: UUID): HolderId? = live(entity)?.by

    /**
     * [entity] is done with: nothing of it is left to blame.
     */
    public fun forget(entity: UUID): Unit = hits.invalidate(entity)

    private fun live(entity: UUID): Hit? {
        val hit = hits.getIfPresent(entity) ?: return null
        if (hit.struck.now - hit.tick <= SETTLE_TICKS || hit.struck.fused) return hit
        hits.invalidate(entity)
        return null
    }
}
