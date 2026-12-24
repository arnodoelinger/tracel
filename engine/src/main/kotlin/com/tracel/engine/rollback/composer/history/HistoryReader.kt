package com.tracel.engine.rollback.composer.history

import com.tracel.engine.log.TransactionLog
import com.tracel.engine.log.WorldLog
import com.tracel.engine.log.foreign.ForeignHistory
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.ChangeSubject
import com.tracel.engine.model.world.WorldChange
import com.tracel.engine.rollback.world.Rules
import java.util.UUID

/**
 * Reads the [History] a plan is made from. Blocks are not in it: they are read a tile at a time.
 */
internal class HistoryReader(
    private val worldLog: WorldLog,
    private val log: TransactionLog,
    private val foreign: ForeignHistory,
    private val rules: Rules,
) {
    suspend fun read(filter: LookupFilter, structure: Boolean, material: Boolean): History {
        val asked = filter.copy(
            limit = Int.MAX_VALUE,
            offset = 0,
            excludedCauses = buildSet {
                addAll(filter.excludedCauses)
                add(CauseKind.ROLLBACK)
                add(CauseKind.INVOLUTION)
            },
        )
        val importedBelow = foreign.importedBelow()
        val found = if (structure) worldLog.entityEnds(asked) else emptyList()
        // Asked for this way, transactions come with their lots
        val moved = if (structure || material) {
            worldLog.queryTogether(log, asked, includeWorld = false).second
        } else emptyList()

        val picked = found.since(importedBelow) { it.seq.raw }
        val txns = moved.since(importedBelow) { it.seq.raw }
        val trail = trailOf(picked, asked)
        val laid = trail?.let { worldLog.entityEnds(it) }.orEmpty().since(importedBelow) { it.seq.raw }
        val entities = if (laid.isEmpty()) picked else (picked + laid).distinctBy { it.seq }
        return History(
            filters = listOfNotNull(asked, trail),
            entities = entities,
            risen = risen(entities, asked),
            txns = txns,
            imported = (found.size - picked.size) + (moved.size - txns.size),
            importedBelow = importedBelow,
        )
    }

    private fun trailOf(entities: List<WorldChange>, asked: LookupFilter): LookupFilter? {
        val layers = HashSet<HolderId>()
        for (change in entities) {
            (val entity, val type, val before) = change.subject as? ChangeSubject.Entity ?: continue
            if (before == null && rules.leavesTrail(type)) layers += HolderId.Entity(entity)
        }
        if (layers.isEmpty()) return null
        return asked.copy(holders = layers, region = null, actions = emptySet(), materials = emptySet())
    }

    private suspend fun risen(entities: List<WorldChange>, asked: LookupFilter): Set<UUID> {
        val deathsCount = asked.actions.isEmpty() || ActionKind.ENTITY_REMOVE in asked.actions
        if (!deathsCount || entities.none { it.action == ActionKind.ENTITY_CHANGE }) return emptySet()
        return worldLog.entityEnds(asked.copy(actions = setOf(ActionKind.ENTITY_REMOVE)))
            .mapNotNullTo(HashSet()) { (it.subject as? ChangeSubject.Entity)?.entity }
    }
}

private inline fun <T> List<T>.since(first: Long, seq: (T) -> Long): List<T> =
    if (first <= 0L) this else filter { seq(it) >= first }
