package com.tracel.engine.log.lookup

import com.tracel.engine.log.TransactionLog
import com.tracel.engine.log.WorldLog
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.model.world.WorldId
import java.util.*

/**
 * One question for the [TransactionLog] and the [WorldLog] alike.
 *
 * Every field that is set narrows the answer; a filter with nothing set lets
 * everything through.
 */
public data class LookupFilter(
    public val holders: Set<HolderId> = emptySet(),
    public val excludedHolders: Set<HolderId> = emptySet(),
    public val materials: Set<String> = emptySet(),
    public val itemKeys: Set<ItemKey> = emptySet(),
    public val blockMaterials: Set<String> = emptySet(),
    public val causes: Set<CauseKind> = emptySet(),
    public val worldCauses: Set<CauseKind>? = null,
    public val excludedCauses: Set<CauseKind> = emptySet(),
    public val actions: Set<ActionKind> = emptySet(),
    public val since: Long? = null,
    public val until: Long? = null,
    public val region: LookupRegion? = null,
    public val world: WorldId? = null,
    public val entity: UUID? = null,
    public val entityTypes: Set<String> = emptySet(),
    public val excludedActions: Set<ActionKind> = emptySet(),
    public val excludedMaterials: Set<String> = emptySet(),
    public val excludedBlockMaterials: Set<String> = emptySet(),
    public val excludedItemKeys: Set<ItemKey> = emptySet(),
    public val excludedEntityTypes: Set<String> = emptySet(),
    public val match: ChangeMatch? = null,
    public val bookkeeping: Boolean = false,
    public val limit: Int = 100,
    public val offset: Int = 0,
) {
    /**
     * Whether something that happened at [epochMillis] lies between [since]
     * and [until], either end left open if unset.
     */
    public fun admitsTime(epochMillis: Long): Boolean =
        (since == null || epochMillis >= since) && (until == null || epochMillis <= until)

    /**
     * Whether [cause] is one of [among], or [among] is empty, and is not
     * one of [excludedCauses].
     */
    public fun admitsCause(cause: CauseKind, among: Set<CauseKind> = causes): Boolean =
        (among.isEmpty() || cause in among) && (excludedCauses.isEmpty() || cause !in excludedCauses)
}
