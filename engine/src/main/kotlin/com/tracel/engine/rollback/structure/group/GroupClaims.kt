package com.tracel.engine.rollback.structure.group

import com.tracel.model.rollback.Joined
import com.tracel.model.rollback.StructureStep
import java.util.concurrent.atomic.AtomicIntegerArray

private const val CLAIM_CHECK_EVERY = 16

/**
 * The groups, besides group [index], that the thread calling may take right now,
 * and [index] itself: each group goes to one thread only. Without touching the world.
 *
 * [ready] says which groups may be taken yet; [stop] is asked every so often, and when
 * it says yes the thread takes no more of the others. [owns] says whether the thread may
 * write where a group is.
 */
public fun <T : StructureStep> claimOwned(
    index: Int,
    groups: List<List<T>>,
    claimed: AtomicIntegerArray,
    ready: AtomicIntegerArray?,
    stop: () -> Boolean,
    owns: (T) -> Boolean,
): List<T> {
    if (claimed.get(index) != 0) return emptyList()
    val mine = ArrayList<List<T>>()
    var stopped = false
    for (other in groups.indices) {
        if (other != index) {
            if (stopped) continue
            if (other and (CLAIM_CHECK_EVERY - 1) == 0 && stop()) {
                stopped = true
                continue
            }
        }
        if (other != index && (
                    claimed.get(other) != 0 ||
                            (ready != null && ready.get(other) == 0) ||
                            !owns(groups[other].first())
                    )
        ) continue
        if (!claimed.compareAndSet(other, 0, 1)) continue
        mine += groups[other]
    }
    return Joined.of(mine)
}
