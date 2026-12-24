package com.tracel.engine.rollback.composer.history

import com.tracel.engine.log.WorldLog
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.world.ChangeSubject
import com.tracel.engine.rollback.structure.setAside

/**
 * What somebody has changed after a job ran: that is theirs, and is not written over again.
 */
internal class TouchedSince(private val worldLog: WorldLog) {
    /**
     * [job] without the places and entities somebody has had their hands on since.
     */
    suspend fun leftOutOf(job: RollbackJobRecord): RollbackJobRecord {
        val later = worldLog.query(LookupFilter(since = job.executedAtMillis, limit = Int.MAX_VALUE))
            .filter { it.causedBy != null }
        if (later.isEmpty()) return job
        val entities = later.mapNotNullTo(HashSet()) { (it.subject as? ChangeSubject.Entity)?.entity }
        val cells = later.mapNotNullTo(HashSet()) { (val at, val subject) -> at.takeIf { subject is ChangeSubject.Block } }
        fun untouched(steps: List<StructureStep>) = steps.setAside(cells) { step ->
            when (step) {
                is StructureStep.SetBlock -> step.at in cells
                is StructureStep.SpawnEntity -> step.entity in entities
                is StructureStep.RemoveEntity -> step.entity in entities
            }
        }.second
        return job.copy(create = untouched(job.create), destroy = untouched(job.destroy))
    }
}
