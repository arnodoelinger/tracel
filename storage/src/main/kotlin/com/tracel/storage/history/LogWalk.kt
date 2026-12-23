package com.tracel.storage.history

import com.tracel.annotations.Locked
import com.tracel.engine.log.lookup.HistoryWalk
import com.tracel.storage.StorageUnit
import com.tracel.storage.TracelStorage
import com.tracel.storage.chrono.query.Hit
import com.tracel.storage.chrono.query.NewestWalk
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val GROUP_STEP = 64

/**
 * Log walk.
 */
class LogWalk<T> internal constructor(
    private val storage: TracelStorage,
    private val walk: NewestWalk?,
    private val together: ((Hit, Hit) -> Boolean)? = null,
    private val make: StorageUnit.(List<Hit>) -> List<T>,
) : HistoryWalk<T> {
    internal val lock = Mutex()
    private val carry = ArrayList<Hit>()

    val read: Long get() = walk?.given ?: 0L

    override suspend fun next(max: Int): List<T> = nextRows(max)

    @Locked
    internal suspend fun nextRowsLocked(max: Int): List<T> {
        val walk = walk ?: return emptyList()
        return storage.read {
            while (true) {
                val hits = ArrayList<Hit>(carry)
                carry.clear()
                if (hits.size < max) hits += walk.next(this, max - hits.size)
                if (hits.isEmpty()) return@read emptyList()
                if (together != null) whole(walk, hits, together)
                val made = make(hits)
                if (made.isNotEmpty()) return@read made
            }
            @Suppress("UNREACHABLE_CODE")
            emptyList()
        }
    }

    /**
     * After the end: the next call looks again below the last entry,
     * for what was written there meanwhile.
     */
    fun reopen() {
        walk?.reopen()
    }

    private fun StorageUnit.whole(walk: NewestWalk, hits: ArrayList<Hit>, together: (Hit, Hit) -> Boolean) {
        while (true) {
            val more = walk.next(this, GROUP_STEP)
            val cut = more.indexOfFirst { !together(hits.last(), it) }
            if (cut < 0) {
                hits += more
                if (more.size < GROUP_STEP) return
                continue
            }
            hits += more.subList(0, cut)
            carry += more.subList(cut, more.size)
            return
        }
    }

    companion {
        fun <T> empty(storage: TracelStorage): LogWalk<T> = LogWalk(storage, null) { emptyList() }
    }
}
