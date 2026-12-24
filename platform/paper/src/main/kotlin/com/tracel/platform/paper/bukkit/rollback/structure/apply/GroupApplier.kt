package com.tracel.platform.paper.bukkit.rollback.structure.apply

import com.tracel.annotations.Restoring
import com.tracel.annotations.Throttled
import com.tracel.engine.model.rollback.StructureReport
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.rollback.world.SharedSink
import com.tracel.platform.paper.bukkit.rollback.structure.StructureRun
import com.tracel.platform.paper.bukkit.rollback.structure.WriteGroup
import com.tracel.platform.paper.rollback.StructureRestorer
import com.tracel.platform.paper.services.monitoring.Throttle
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
    group: WriteGroup,
    force: Boolean,
    keepCargoFor: Set<UUID>,
    ledgerCargoFor: Set<UUID>,
    ledgerHeldBy: Set<UUID>,
    dumpHeldCargo: Boolean,
    driftOnly: Boolean,
    deferred: SharedSink<StructureStep>,
): StructureReport = StructureRun(
    this, throttle, world, group, force, keepCargoFor, ledgerCargoFor, ledgerHeldBy, dumpHeldCargo, driftOnly, deferred,
).run()
