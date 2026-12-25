package com.tracel.engine.log.memory

import com.tracel.annotations.RunsOn
import com.tracel.annotations.SingleWriter
import com.tracel.annotations.ThreadContext
import com.tracel.engine.common.SingleWriterGuard
import com.tracel.engine.log.WearLog
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.lot.WearMark
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

@SingleWriter
@RunsOn(ThreadContext.STORAGE)
class InMemoryWearLog : WearLog {
    private val writer = SingleWriterGuard()
    private val byLot = ConcurrentHashMap<LotId, CopyOnWriteArrayList<WearMark>>()

    override suspend fun record(mark: WearMark) {
        writer.checkIn()
        byLot.getOrPut(mark.lotId) { CopyOnWriteArrayList() } += mark
    }

    override suspend fun marksOf(lots: Collection<LotId>): Map<LotId, List<WearMark>> {
        val out = HashMap<LotId, List<WearMark>>()
        for (lot in lots) byLot[lot]?.takeIf { it.isNotEmpty() }?.let { out[lot] = it.toList() }
        return out
    }
}
