package com.tracel.storage.lsm.table

import com.tracel.storage.lsm.iter.AbstractRun
import java.lang.foreign.MemorySegment
import java.util.*

/**
 * A segment without the rows in [dead], from the first row on.
 */
internal class LiveRun(reader: SegmentFileReader, private val dead: BitSet) : AbstractRun() {
    private val run = SegmentRun(reader)
    private var at = 0

    override fun seek(internalKey: ByteArray, length: Int) {
        require(length == 0) { "A run that counts its rows only starts at the first one." }
        run.seek(internalKey, length)
        at = 0
        settle()
    }

    override fun next() {
        run.next()
        at++
        settle()
    }

    override fun sequence(): Long = run.sequence()

    override fun isDeletion(): Boolean = run.isDeletion()

    override fun value(): MemorySegment? = run.value()

    override fun userKeyBytes(): ByteArray = run.userKeyBytes()

    private fun settle() {
        while (run.valid && dead[at]) {
            run.next()
            at++
        }
        valid = run.valid
        keySegment = run.keySegment
        keyOffset = run.keyOffset
        keyLength = run.keyLength
        userKeyLength = run.userKeyLength
    }
}
