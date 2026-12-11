package com.tracel.storage.rollback

import com.tracel.engine.rollback.foreign.ForeignStep
import com.tracel.engine.rollback.foreign.ForeignSteps
import com.tracel.storage.TracelStorage
import com.tracel.storage.codec.Tag
import com.tracel.storage.util.eachRow
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.nio.ByteBuffer

/**
 * One row per step, keyed by its sequence number.
 *
 * Steps are few, only what addons mark as reversible, so finding one by
 * job or kind scans them all.
 */
class StoredForeignSteps(private val storage: TracelStorage) : ForeignSteps {
    override suspend fun stage(steps: List<ForeignStep>) {
        if (steps.isEmpty()) return
        storage.write {
            for (step in steps) {
                val key = Tag.FOREIGN_STEP[step.seq]
                if (get(key) == null) put(key, encode(step))
            }
        }
    }

    override suspend fun bind(job: Long, seqs: LongArray) {
        if (seqs.isEmpty()) return
        storage.write {
            for (seq in seqs) {
                val key = Tag.FOREIGN_STEP[seq]
                val kept = get(key)?.let { decode(seq, it) } ?: continue
                put(key, encode(kept.copy(job = job)))
            }
        }
    }

    override suspend fun ofJob(job: Long): List<ForeignStep> = all().filter { it.job == job }

    override suspend fun ofKind(kind: String): List<ForeignStep> = all().filter { it.kind == kind }

    override suspend fun told(seq: Long, undone: Boolean, generation: Int) {
        storage.write {
            val key = Tag.FOREIGN_STEP[seq]
            val kept = get(key)?.let { decode(seq, it) } ?: return@write
            if (generation <= kept.generation) return@write
            put(key, encode(kept.copy(undone = undone, generation = generation)))
        }
    }

    private suspend fun all(): List<ForeignStep> = storage.read {
        val out = ArrayList<ForeignStep>()
        eachRow(Tag.FOREIGN_STEP.prefix) { cursor -> out += decode(cursor.keyU64(1), cursor.value()) }
        out
    }

    companion {
        private const val NO_JOB = -1L

        private fun encode(step: ForeignStep): ByteArray {
            val kind = step.kind.encodeToByteArray()
            val text = step.text.encodeToByteArray()
            return ByteBuffer.allocate(4 + kind.size + 4 + text.size + 1 + 4 + 8)
                .putInt(kind.size).put(kind)
                .putInt(text.size).put(text)
                .put(if (step.undone) 1 else 0)
                .putInt(step.generation)
                .putLong(step.job ?: NO_JOB)
                .array()
        }

        private fun decode(seq: Long, value: MemorySegment): ForeignStep = decode(seq, value.toArray(ValueLayout.JAVA_BYTE))

        private fun decode(seq: Long, value: ByteArray): ForeignStep {
            val buffer = ByteBuffer.wrap(value)
            val kind = ByteArray(buffer.getInt()).also(buffer::get).decodeToString()
            val text = ByteArray(buffer.getInt()).also(buffer::get).decodeToString()
            val undone = buffer.get() == 1.toByte()
            val generation = buffer.getInt()
            val job = buffer.getLong().takeIf { it != NO_JOB }
            return ForeignStep(seq, kind, text, undone, generation, job)
        }
    }
}
