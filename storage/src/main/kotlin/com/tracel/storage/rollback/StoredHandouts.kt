package com.tracel.storage.rollback

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.rollback.material.delivery.Handout
import com.tracel.engine.rollback.material.delivery.Handouts
import com.tracel.engine.rollback.material.delivery.Round
import com.tracel.storage.TracelStorage
import com.tracel.storage.codec.Keys
import com.tracel.storage.codec.Scalar
import com.tracel.storage.codec.Tag

/**
 * Which players a job has served, beside the steps it has run.
 */
class StoredHandouts(private val storage: TracelStorage) : Handouts {
    override suspend fun begin(round: Round, holder: HolderId) = mark(round, holder, System.currentTimeMillis())

    override suspend fun done(round: Round, holder: HolderId) = mark(round, holder, DONE)

    override suspend fun find(round: Round, holder: HolderId): Handout? = storage.read {
        val id = storage.interning.findHolderId(this, holder) ?: return@read null
        get(keyOf(round, id))?.let(Scalar::asLong)?.let { Handout(it == DONE, it) }
    }

    private suspend fun mark(round: Round, holder: HolderId, value: Long) = storage.write {
        put(keyOf(round, storage.interning.internHolder(this, holder)), Scalar.long(value))
    }

    private fun keyOf(round: Round, holder: Int): ByteArray {
        val kind = when {
            round.undo -> if (round.gives) Keys.UNDO_GAVE else Keys.UNDO_TOOK
            else -> if (round.gives) Keys.ROLLBACK_GAVE else Keys.ROLLBACK_TOOK
        }
        return Tag.APPLIED[kind, round.job.raw, holder]
    }

    companion {
        private const val DONE = 0L
    }
}
