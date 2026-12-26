package com.tracel.platform.common.capture.material.drop

import com.tracel.annotations.Unstable
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.tick.tickMap
import com.tracel.platform.common.util.geometry.Place
import java.util.concurrent.atomic.AtomicLong

/**
 * Binds a hull drop to the [HolderId.PlacedEntity] that died.
 */
@Unstable
public class HullDrop {
    private data class Claim(
        val at: Place,
        val holder: HolderId.PlacedEntity,
        val key: ItemKey,
        val by: HolderId?,
    )

    private val next = AtomicLong()
    private val claims = tickMap<Long, Claim>(ttlTicks = 20L)

    /**
     * What a hull spawn is bound to, and who broke it.
     */
    public data class Hull(val holder: HolderId.PlacedEntity, val by: HolderId?)

    /**
     * [holder] drops [key] at [at].
     *
     * Call from the break / death event, before vanilla spawns the item. [take] on that spawn
     * returns this holder.
     *
     * The floor item keeps the same lot.
     */
    public fun expect(at: Place, holder: HolderId.PlacedEntity, key: ItemKey, by: HolderId? = null) {
        claims.put(next.incrementAndGet(), Claim(at, holder, key, by))
    }

    /**
     * Bind a nearby hull spawn to the [HolderId.PlacedEntity] that [expect]ed this [key].
     */
    public fun take(at: Place, key: ItemKey): Hull? {
        val radiusSq = MATCH_RADIUS * MATCH_RADIUS
        var bestId: Long? = null
        var bestDist = Double.MAX_VALUE
        var best: Claim? = null
        claims.forEachFresh { id, claim ->
            if (claim.key != key) return@forEachFresh
            val d = claim.at.distanceSq(at)
            if (d <= radiusSq && d < bestDist) {
                bestDist = d
                bestId = id
                best = claim
            }
        }
        bestId?.let(claims::remove)
        return best?.let { (val holder, val by) -> Hull(holder, by) }
    }

    companion {
        private const val MATCH_RADIUS = 2.0
    }
}
