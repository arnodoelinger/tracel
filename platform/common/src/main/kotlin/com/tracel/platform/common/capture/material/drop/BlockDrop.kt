package com.tracel.platform.common.capture.material.drop

import com.tracel.annotations.Unstable
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.common.util.geometry.center
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * Claim windows that bind vanilla item spawns to the block they left.
 */
@Unstable
public class BlockDrop {
    public data class ClaimedDrop(val itemKey: ItemKey, val quantity: Long, val entity: HolderId)
    public data class ReleaseResult(val unclaimed: Map<ItemKey, Long>, val claimed: List<ClaimedDrop>)

    private class Release(at: BlockPos) {
        val at = at.center
        val remaining = ConcurrentHashMap<ItemKey, Long>()
        val claimed = CopyOnWriteArrayList<ClaimedDrop>()
    }

    private val releases = ConcurrentHashMap<Long, Release>()
    private val nextToken = AtomicLong()

    /**
     * Open the claim window before [credit].
     */
    public fun open(at: BlockPos): Long {
        val token = nextToken.incrementAndGet()
        releases[token] = Release(at)
        return token
    }

    /**
     * Believed stock, filled after the storage hop; the window is already open.
     */
    public fun credit(token: Long, believed: Map<ItemKey, Long>) {
        val release = releases[token] ?: return
        for ([itemKey, quantity] in believed) release.remaining[itemKey] = quantity
    }

    /**
     * The window a drop spawning at this point will most likely be claimed by, or `null`
     * if none is open near.
     */
    public fun nearestToken(at: Place): Long? {
        val radiusSq = MATCH_RADIUS * MATCH_RADIUS
        return releases.entries
            .filter { [_, release] -> release.at.distanceSq(at) <= radiusSq }
            .minByOrNull { [_, release] -> release.at.distanceSq(at) }
            ?.key
    }

    /**
     * Prefer a nearby release that believed it held this item over a closer empty one,
     * so chest contents are not credited to the stone beside it. If none did, the one that
     * was nearest when the drop appeared, [token], comes first.
     */
    public fun claim(
        at: Place,
        itemKey: ItemKey,
        quantity: Long,
        entity: HolderId,
        token: Long? = null,
    ): Long {
        val radiusSq = MATCH_RADIUS * MATCH_RADIUS
        val nearby = releases.values.filter { it.at.distanceSq(at) <= radiusSq }
        if (nearby.isEmpty()) return 0L

        val backed = nearby.filter { (it.remaining[itemKey] ?: 0L) > 0L }.minByOrNull { it.at.distanceSq(at) }
        if (backed != null) {
            var claimed = 0L
            backed.remaining.compute(itemKey) { _, left ->
                val have = left ?: 0L
                claimed = minOf(have, quantity)
                (have - claimed).takeIf { it > 0 }
            }
            if (claimed > 0) backed.claimed += ClaimedDrop(itemKey, claimed, entity)
            if (claimed >= quantity) return claimed

            // Surplus still claims here so mint-then-move can attach it to this block, not a mint from nowhere
            backed.claimed += ClaimedDrop(itemKey, quantity - claimed, entity)
            return quantity
        }

        val nearest = token?.let(releases::get) ?: nearby.minByOrNull { it.at.distanceSq(at) } ?: return 0L
        nearest.claimed += ClaimedDrop(itemKey, quantity, entity)
        return quantity
    }

    /**
     * Close the window; leftover believed stock is the burn remainder (vanilla never dropped it).
     */
    public fun finish(token: Long): ReleaseResult {
        val release = releases.remove(token) ?: return ReleaseResult(emptyMap(), emptyList())
        return ReleaseResult(release.remaining.toMap(), release.claimed.toList())
    }

    companion {
        private const val MATCH_RADIUS = 1.5
    }
}
