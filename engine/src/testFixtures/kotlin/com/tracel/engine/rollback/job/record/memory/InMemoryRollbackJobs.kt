package com.tracel.engine.rollback.job.record.memory

import com.tracel.annotations.RunsOn
import com.tracel.annotations.SingleWriter
import com.tracel.annotations.ThreadContext
import com.tracel.engine.common.SingleWriterGuard
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.rollback.job.RollbackJobs
import com.tracel.engine.rollback.job.RollbackStatus

@SingleWriter
@RunsOn(ThreadContext.STORAGE)
class InMemoryRollbackJobs : RollbackJobs {
    private val writer = SingleWriterGuard()
    private val records = mutableMapOf<RollbackJobId, RollbackJobRecord>()
    private val stack = ArrayDeque<RollbackJobId>()

    override suspend fun save(record: RollbackJobRecord) {
        writer.checkIn()
        records[record.id] = record
        if (record.id !in stack) stack.addLast(record.id)
        val own = stack.filter { records[it]?.by == record.by }
        for (evicted in own.take(maxOf(0, own.size - RollbackJobs.UNDO_DEPTH))) {
            stack.remove(evicted)
            records.remove(evicted)
        }
    }

    override suspend fun begin(record: RollbackJobRecord) = Unit

    override suspend fun rehearse(steps: List<StructureStep>) = Unit

    override suspend fun ready(id: RollbackJobId) = Unit

    override suspend fun finish(planned: RollbackJobRecord, create: List<StructureStep>, destroy: List<StructureStep>) =
        save(planned.copy(create = create, destroy = destroy))

    override suspend fun undoing(id: RollbackJobId) = Unit

    override suspend fun stays(id: RollbackJobId) = Unit

    override suspend fun undone(id: RollbackJobId) = markUndone(id)

    override suspend fun cutShort(): Map<RollbackJobId, RollbackStatus> = emptyMap()

    override suspend fun settled(id: RollbackJobId, status: RollbackStatus) = Unit

    override suspend fun find(id: RollbackJobId): RollbackJobRecord? = records[id]

    override suspend fun undoable(limit: Int): List<RollbackJobId> = stack.reversed().take(limit)

    override suspend fun undoableBy(by: HolderId?, limit: Int): List<RollbackJobId> =
        stack.reversed().filter { records[it]?.by == by }.take(limit)

    override suspend fun isUndoable(id: RollbackJobId): Boolean = id in stack

    override suspend fun markUndone(id: RollbackJobId) {
        writer.checkIn()
        stack.remove(id)
        records.remove(id)
    }
}
