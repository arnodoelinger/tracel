package com.tracel.engine.rollback.material.wear

import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.rollback.material.Materials
import com.tracel.engine.rollback.material.deltas.Deltas
import com.tracel.engine.rollback.world.Rules

/**
 * Tools [job] moved go back to the damage they had at the time it went back to.
 */
internal suspend fun Materials.rewear(job: RollbackJobRecord, deltas: Deltas, rules: Rules) {
    val asOf = job.targetTimeMillis ?: return
    if (deltas.values.none { moved -> moved.keys.any(rules::wears) }) return
    rewear(job.plan, job.target, job.id, asOf)
}
