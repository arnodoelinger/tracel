package com.tracel.platform.common.capture.material

import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.store.BlockNotes
import com.tracel.platform.common.util.concurrent.DiskMirror

/**
 * The page a lectern's book lay open at when it left.
 */
public object LecternPages {
    private val byLectern = DiskMirror<BlockPos, Int>()

    /**
     * Starts from what [store] holds. Before any listener runs.
     */
    public fun open(store: BlockNotes) {
        byLectern.open(store.loadAll(), store::putAll)
    }

    /**
     * Left a lectern at [at] with its book open at [page].
     *
     * If [page] is 0, the lectern is no longer tracked.
     */
    public fun left(at: BlockPos, page: Int) {
        if (page > 0) byLectern.put(at, page) else byLectern.remove(at)
    }

    /**
     * @return the page a lectern's book was open at when it left,
     * or `null` if it is not tracked.
     */
    public fun take(at: BlockPos): Int? = byLectern.remove(at)

    public suspend fun flush(): Unit = byLectern.flush()

    /**
     * Forget all lecterns and their pages.
     */
    public fun forgetAll(): Unit = byLectern.forgetAll()
}
