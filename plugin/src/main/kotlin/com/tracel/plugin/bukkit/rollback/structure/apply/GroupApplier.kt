package com.tracel.plugin.bukkit.rollback.structure.apply

import com.tracel.annotations.Restoring
import com.tracel.annotations.Throttled
import com.tracel.engine.rollback.structure.StepSink
import com.tracel.engine.rollback.structure.StructureStep
import com.tracel.engine.rollback.result.report.StructureReport
import com.tracel.plugin.bukkit.rollback.structure.StructureRun
import com.tracel.plugin.rollback.StructureRestorer
import com.tracel.plugin.services.monitoring.Throttle
import org.bukkit.World
import java.util.*

/**
 * Apply group structure, a slice of a tick at a time.
 */
@Throttled
@Restoring
internal suspend fun StructureRestorer.applyGroup(
    throttle: Throttle,
    world: World,
    steps: List<StructureStep>,
    force: Boolean,
    keepCargoFor: Set<UUID>,
    ledgerCargoFor: Set<UUID>,
    ledgerHeldBy: Set<UUID>,
    dumpHeldCargo: Boolean,
    driftOnly: Boolean,
    deferred: StepSink,
): StructureReport = StructureRun(
    this, throttle, world, steps, force, keepCargoFor, ledgerCargoFor, ledgerHeldBy, dumpHeldCargo, driftOnly, deferred,
).run()
