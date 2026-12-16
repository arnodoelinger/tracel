package com.tracel.platform.paper.api.rollback

import com.tracel.api.result.Res
import com.tracel.api.rollback.RollbackError
import com.tracel.api.world.LookupArea
import com.tracel.model.world.Box
import com.tracel.model.world.TILE_SHIFT

/**
 * Areas plugins hold for themselves while they roll back. Two holds never overlap,
 * and a plugin's rollback never reaches into another's hold.
 *
 * Only API rollbacks look here; `/tracel rollback` has the one gate to keep it apart.
 */
internal class Borrows {
    private val held = ArrayList<Lease>()

    /**
     * One hold. [expired] is set when its block ends, and everything made from
     * it stops working.
     */
    class Lease(val plugin: String, val area: LookupArea) {
        @Volatile
        var expired: Boolean = false; private set

        fun expire() {
            expired = true
        }
    }

    /**
     * Holds [area] for [plugin], or names who holds part of it already.
     */
    @Synchronized
    fun take(plugin: String, area: LookupArea): Res<Lease, RollbackError> {
        held.firstOrNull { overlap(it.area, area) }?.let { return Res.Err(RollbackError.Borrowed(it.plugin)) }
        return Res.Ok(Lease(plugin, area).also { held += it })
    }

    /**
     * Releases [lease].
     */
    @Synchronized
    fun release(lease: Lease) {
        lease.expire()
        held.remove(lease)
    }

    /**
     * Who other than [plugin] holds part of [area], or `null`. No area is every area.
     */
    @Synchronized
    fun heldAgainst(plugin: String, area: LookupArea?): String? =
        held.firstOrNull { it.plugin != plugin && (area == null || overlap(it.area, area)) }?.plugin

    companion {
        fun within(inner: LookupArea, outer: LookupArea): Boolean =
            inner.world == outer.world && box(inner).within(box(outer))

        fun overlap(one: LookupArea, other: LookupArea): Boolean =
            one.world == other.world && box(one).overlaps(box(other))

        private fun box(area: LookupArea): Box = when (area) {
            is LookupArea.Around -> with(area.center) {
                val r = area.radius
                if (area.anyHeight) Box(x - r, x + r, Int.MIN_VALUE, Int.MAX_VALUE, z - r, z + r)
                else Box(x - r, x + r, y - r, y + r, z - r, z + r)
            }
            is LookupArea.Cube ->
                if (area.anyHeight) Box(area.minX, area.maxX, Int.MIN_VALUE, Int.MAX_VALUE, area.minZ, area.maxZ)
                else Box(area.minX, area.maxX, area.minY, area.maxY, area.minZ, area.maxZ)
            is LookupArea.Chunks -> with(area.center) {
                val r = area.radius
                Box(
                    ((x shr TILE_SHIFT) - r) shl TILE_SHIFT, (((x shr TILE_SHIFT) + r + 1) shl TILE_SHIFT) - 1,
                    Int.MIN_VALUE, Int.MAX_VALUE,
                    ((z shr TILE_SHIFT) - r) shl TILE_SHIFT, (((z shr TILE_SHIFT) + r + 1) shl TILE_SHIFT) - 1,
                )
            }
            is LookupArea.World -> Box()
        }
    }
}
