package com.tracel.platform.common.capture.material.drop

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.tick.tickMap
import com.tracel.platform.common.util.geometry.Place
import java.util.concurrent.atomic.AtomicLong

/**
 * Items knocked out of frames, on their way to the ground.
 */
public class FramePop {
    private val pops = tickMap<Long, Pop>(TTL_TICKS)
    private val next = AtomicLong()

    /**
     * [key] leaves the frame [holder] [at] this place, on account of whoever hit it.
     */
    public data class Pop(val holder: HolderId, val by: HolderId?, val at: Place, val key: ItemKey)

    public fun expect(pop: Pop) {
        pops.put(next.incrementAndGet(), pop)
    }

    /**
     * What a [key] that landed [at] this place came out of.
     */
    internal fun take(at: Place, key: ItemKey): Pop? {
        var best: Pair<Long, Pop>? = null
        var bestDist = RADIUS * RADIUS
        pops.forEachFresh { id, pop ->
            val d = pop.at.distanceSq(at)
            if (pop.key != key || d > bestDist) return@forEachFresh
            bestDist = d
            best = id to pop
        }
        return best?.let { [id, pop] -> pops.remove(id); pop }
    }

    companion {
        private const val TTL_TICKS = 20L
        private const val RADIUS = 1.5
    }
}
