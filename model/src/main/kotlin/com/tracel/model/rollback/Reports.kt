package com.tracel.model.rollback

import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.world.BlockPos

/**
 * Outcome of a structural restore.
 *
 * [applied] is as performed (live world state), not as planned.
 */
public data class StructureReport(
    val applied: List<StructureStep>,
    val skipped: List<SkippedStep>,
    val overwritten: Int = 0,
) {
    val count: Int get() = applied.size
    val fullyRestored: Boolean get() = skipped.isEmpty()

    /**
     * Full structure report.
     */
    public operator fun plus(other: StructureReport): StructureReport =
        StructureReport(applied + other.applied, skipped + other.skipped, overwritten + other.overwritten)

    companion {
        val empty: StructureReport = StructureReport(emptyList(), emptyList())
    }
}

/**
 * Skipped step of rollback.
 */
public data class SkippedStep(val at: BlockPos, val reason: String)

/**
 * Restoration report after ledger and physical.
 *
 * @param failures the failures encountered during the restoration process
 * @param queued the queued items that are offline deliveries
 * @param spilled the spilled items
 * @param shortfall is what could not be taken and found no give to withhold it from
 */
public data class RestorationReport(
    val failures: Map<HolderId, String>,
    val queued: Map<HolderId, String> = emptyMap(),
    val spilled: Int = 0,
    val shortfall: Map<ItemKey, Long> = emptyMap(),
) {
    val fullyRestored: Boolean get() = failures.isEmpty()
}
