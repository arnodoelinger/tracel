package com.tracel.engine.rollback.composer.history

import com.tracel.engine.common.CellSet
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.blockPos
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.RollbackTarget
import com.tracel.engine.model.rollback.eachPlace
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.packCell
import com.tracel.engine.rollback.job.RollbackJobs

/**
 * Jobs that have to be undone before an older one can be.
 */
internal class NewerJobs(private val jobs: RollbackJobs) {
    /**
     * The ones after [job] that had their hands on the same things.
     */
    suspend fun overlapping(job: RollbackJobRecord): List<RollbackJobId> {
        val mine by lazy { Touched(job) }
        return jobs.undoable(limit = jobs.depth * jobs.depth)
            .filter { it.raw > job.id.raw }
            .filter { other -> jobs.find(other)?.let { mine.meets(it) } ?: false }
    }
}

private class Touched(record: RollbackJobRecord) {
    private val cells = HashMap<WorldId, CellSet>()
    private val holders = HashSet<HolderId>()

    init {
        record.eachTouched(
            place = { world, x, y, z -> cells.getOrPut(world) { CellSet() } += packCell(x, y, z) },
            holder = { holders += it },
        )
    }

    /**
     * Whether [other] had its hands on any of it as well.
     */
    fun meets(other: RollbackJobRecord): Boolean {
        other.eachTouched(
            place = { world, x, y, z -> if (cells[world]?.contains(packCell(x, y, z)) == true) return true },
            holder = { if (it in holders) return true },
        )
        return false
    }
}

private inline fun RollbackJobRecord.eachTouched(
    place: (world: WorldId, x: Int, y: Int, z: Int) -> Unit,
    holder: (HolderId) -> Unit,
) {
    for (steps in arrayOf(create, destroy)) steps.eachPlace { world, x, y, z -> place(world, x, y, z) }
    val given = when (val target = target) {
        is RollbackTarget.Uniform -> listOf(target.holder)
        is RollbackTarget.PerRoot -> target.byRoot.values
    }
    for (some in arrayOf(plan.holders, given)) for (one in some) {
        if (one is HolderId.Source || one is HolderId.Sink || one is HolderId.Escrow) continue
        val at = one.blockPos()
        if (at == null) holder(one) else place(at.world, at.x, at.y, at.z)
    }
}
