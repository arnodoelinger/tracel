package com.tracel.engine.rollback.result.report

import com.tracel.engine.rollback.structure.StructureStep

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

    companion {
        val empty: StructureReport = StructureReport(emptyList(), emptyList())
    }

    /**
     * Full structure report.
     */
    public operator fun plus(other: StructureReport): StructureReport =
        StructureReport(applied + other.applied, skipped + other.skipped, overwritten + other.overwritten)
}
