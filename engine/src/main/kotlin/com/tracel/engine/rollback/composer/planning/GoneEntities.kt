package com.tracel.engine.rollback.composer.planning

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.namedByEntity
import com.tracel.engine.model.transaction.Transaction
import com.tracel.engine.rollback.material.WorldCensus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async

/**
 * Which of the entities a plan meets are no longer in the world. Each is asked about once.
 *
 * The [named] ones are known from the log, before anything is planned, so they are asked about right away.
 */
internal class GoneEntities(
    private val census: WorldCensus,
    named: Set<HolderId>,
    scope: CoroutineScope,
) {
    private val asked = HashSet(named)
    private val first = if (named.isEmpty()) null else scope.async { census.vanishedEntities(named) }

    /**
     * Of those named in the log.
     */
    suspend fun ofNamed(): Set<HolderId> = first?.await().orEmpty()

    /**
     * Those gone among [holders] nobody has asked about yet.
     */
    suspend fun ofNew(holders: Collection<HolderId>): Set<HolderId> {
        val later = holders.filterTo(HashSet()) { it.namedByEntity() && asked.add(it) }
        return if (later.isEmpty()) emptySet() else census.vanishedEntities(later)
    }
}

/**
 * The entities [txns] name as holders.
 */
internal fun namedIn(txns: List<Transaction>): Set<HolderId> {
    val out = HashSet<HolderId>()
    for ([_, _, _, _, _, flows] in txns) {
        for ([_, _, source, destination] in flows) {
            if (source.namedByEntity()) out += source
            if (destination.namedByEntity()) out += destination
        }
    }
    return out
}
