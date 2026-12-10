package com.tracel.engine.rollback.survey

import com.tracel.annotations.Unstable
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.log.lookup.LookupRegion
import com.tracel.model.holder.HolderId
import com.tracel.model.world.BlockPos
import com.tracel.model.world.Box
import com.tracel.model.world.ChangeSubject
import com.tracel.model.world.WorldChange
import com.tracel.engine.rollback.composer.RollbackComposer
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
                material = null,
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
    val known = HashSet<BlockPos>(changes.size)
    for ((val at, val subject) in changes) if (subject is ChangeSubject.Block) known += at

    val missing = LinkedHashSet<BlockPos>()
    for ((val at, val subject1 = subject) in changes) {
        (val before, val after) = subject1 as? ChangeSubject.Block ?: continue
        host.partnerOf(at, before)?.let { if (it !in known) missing += it }
        host.partnerOf(at, after)?.let { if (it !in known) missing += it }
    }
    if (missing.isEmpty()) return changes

    // One query per chunk, over the box its missing cells span, kept to exactly those cells:
    // a scope edge through a row of beds was one full query per bed.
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
    return if (extra.isEmpty()) changes else changes + extra
}
