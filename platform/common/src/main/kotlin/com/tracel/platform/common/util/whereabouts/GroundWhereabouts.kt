package com.tracel.platform.common.util.whereabouts

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.store.GroundPositions
import com.tracel.platform.common.util.geometry.Place
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * Where ground items were last standing.
 */
public class GroundWhereabouts(private val store: GroundPositions) {
    private val recent = EntityWhereabouts(capacity = KEPT_IN_MEMORY)
    private val pending = ConcurrentHashMap<HolderId.ItemEntity, HolderId.Block>()
    private val spots = Collections.synchronizedMap(object : LinkedHashMap<UUID, Spot>() {
        override fun removeEldestEntry(eldest: Map.Entry<UUID, Spot>) = size > KEPT_IN_MEMORY
    })

    companion {
        private const val KEPT_IN_MEMORY = 50_000
    }

    /**
     * Remember a position directly.
     */
    public fun remember(uuid: UUID, at: HolderId.Block) {
        recent.remember(uuid, at)
        pending[HolderId.ItemEntity(uuid)] = at
    }

    /**
     * @return where [uuid] last was, or `null` if nothing ever saw it.
     */
    public suspend fun at(uuid: UUID): HolderId.Block? {
        recent.at(uuid)?.let { return it }
        pending[HolderId.ItemEntity(uuid)]?.let { return it }
        return store.get(HolderId.ItemEntity(uuid))
    }

    /**
     * Remember the very point, not only the block.
     */
    public fun remember(uuid: UUID, at: HolderId.Block, spot: Spot) {
        remember(uuid, at)
        spots[uuid] = spot
    }

    /**
     * Remember that [uuid] is [at] this point.
     */
    public fun remember(uuid: UUID, at: Place): Unit = remember(uuid, HolderId.Block(at.block), Spot(at.x, at.y, at.z))

    /**
     * @return the point [uuid] last lay at, or `null` once it is
     * forgotten: a restart does that.
     */
    public fun spotOf(uuid: UUID): Spot? = spots[uuid]

    /**
     * Commits everything queued.
     */
    public suspend fun flush() {
        if (pending.isEmpty()) return
        val batch = HashMap<HolderId.ItemEntity, HolderId.Block>(pending.size)
        for (item in pending.keys.toList()) {
            pending.remove(item)?.let { batch[item] = it }
        }
        store.putAll(batch)
    }
}

/**
 * A point in a world, to the fraction of a block.
 */
public class Spot(public val x: Double, public val y: Double, public val z: Double)
