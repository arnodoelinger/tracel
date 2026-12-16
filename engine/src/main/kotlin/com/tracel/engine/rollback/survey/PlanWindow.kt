package com.tracel.engine.rollback.survey

import com.tracel.annotations.Unstable
import com.tracel.engine.log.BlockEnds
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.rollback.composer.RollbackComposer
import com.tracel.model.holder.HolderId
import com.tracel.model.world.BlockPos
import com.tracel.model.world.Box
import com.tracel.model.world.ChangeSubject
import com.tracel.model.world.LookupRegion
import com.tracel.model.world.WorldChange
import com.tracel.model.world.unpackCellX
import com.tracel.model.world.unpackCellY
import com.tracel.model.world.unpackCellZ
import java.util.*

@Unstable
private val LAYS_A_TRAIL = setOf("snow_golem")

/**
 * For every entity with trail blocks spawned in-window, fetch its full history and
 * fold in whatever it laid down.
 */
public suspend fun RollbackComposer.withTrails(
    changes: List<WorldChange>,
    windowFilter: LookupFilter,
): List<WorldChange> {
    val layers = LinkedHashSet<UUID>()
    for (change in changes) {
        (val entity, val type, val before) = change.subject as? ChangeSubject.Entity ?: continue
        if (before != null) continue
        if (type.value.substringAfter(':') !in LAYS_A_TRAIL) continue
        layers += entity
    }
    if (layers.isEmpty()) return changes

    val seen = changes.mapTo(HashSet()) { it.seq }
    val extra = ArrayList<WorldChange>()
    for (layer in layers) {
        val trail = host.worldLog.query(
            windowFilter.copy(
                holders = setOf(HolderId.Entity(layer)),
                region = null,
                actions = emptySet(),
                materials = emptySet(),
            ),
        )
        for (change in trail) if (seen.add(change.seq)) extra += change
    }
    return if (extra.isEmpty()) changes else changes + extra
}

/**
 * Fetch missing partner cells (e.g. bads).
 */
public suspend fun RollbackComposer.withStructuralPartners(
    changes: List<WorldChange>,
    windowFilter: LookupFilter,
): List<WorldChange> {
    val missing = LinkedHashSet<BlockPos>()
    for ((val at, val subject1 = subject) in changes) {
        (val before, val after) = subject1 as? ChangeSubject.Block ?: continue
        host.partnerOf(at, before)?.let { missing += it }
        host.partnerOf(at, after)?.let { missing += it }
    }
    if (missing.isEmpty()) return changes

    for ((val at, val subject) in changes) if (subject is ChangeSubject.Block) missing -= at
    if (missing.isEmpty()) return changes
    val extra = partnerRows(missing, windowFilter)
    return if (extra.isEmpty()) changes else changes + extra
}

/**
 * [withStructuralPartners] for ends read as columns.
 */
public suspend fun RollbackComposer.partnerRows(ends: List<BlockEnds>, windowFilter: LookupFilter): List<WorldChange> {
    val missing = LinkedHashSet<BlockPos>()
    for (world in ends) {
        val shapes = world.shapes
        val origin = BlockPos(world.world, 0, 0, 0)
        val paired = BooleanArray(shapes.size) { host.partnerOf(origin, shapes[it]) != null }
        if (paired.none { it }) continue
        fun check(i: Int, id: Int) {
            if (!paired[id]) return
            val key = world.cells[i]
            val at = BlockPos(world.world, unpackCellX(key), unpackCellY(key), unpackCellZ(key))
            val partner = host.partnerOf(at, shapes[id]) ?: return
            if (!world.holds(partner)) missing += partner
        }
        for (i in 0 until world.size) {
            check(i, world.oldestBefore[i])
            check(i, world.oldestAfter[i])
            check(i, world.newestBefore[i])
            check(i, world.newestAfter[i])
        }
    }
    return if (missing.isEmpty()) emptyList() else partnerRows(missing, windowFilter)
}

// chunk x, chunk z, y, z, x
private fun BlockEnds.holds(at: BlockPos): Boolean {
    if (at.world != world) return false
    var low = 0
    var high = size - 1
    while (low <= high) {
        val mid = (low + high) ushr 1
        val key = cells[mid]
        val x = unpackCellX(key)
        val z = unpackCellZ(key)
        val order = (x shr 4).compareTo(at.x shr 4).orElse { (z shr 4).compareTo(at.z shr 4) }
            .orElse { unpackCellY(key).compareTo(at.y) }
            .orElse { (z and 15).compareTo(at.z and 15) }
            .orElse { (x and 15).compareTo(at.x and 15) }
        when {
            order < 0 -> low = mid + 1
            order > 0 -> high = mid - 1
            else -> return true
        }
    }
    return false
}

private inline fun Int.orElse(next: () -> Int): Int = if (this != 0) this else next()

private suspend fun RollbackComposer.partnerRows(missing: Set<BlockPos>, windowFilter: LookupFilter): List<WorldChange> {
    val extra = ArrayList<WorldChange>()
    for ([chunk, cells] in missing.groupBy { (val world, val x, val z) -> Triple(world, x shr 4, z shr 4) }) {
        val [world, cx, cz] = chunk
        val box = LookupRegion(
            world = world,
            minTileX = cx, maxTileX = cx,
            minTileZ = cz, maxTileZ = cz,
            box = Box(
                minX = cells.minOf { it.x }, maxX = cells.maxOf { it.x },
                minY = cells.minOf { it.y }, maxY = cells.maxOf { it.y },
                minZ = cells.minOf { it.z }, maxZ = cells.maxOf { it.z },
            ),
        )
        val wanted = cells.toHashSet()
        host.worldLog.query(windowFilter.copy(region = box)).filterTo(extra) { it.at in wanted }
    }
    return extra
}
