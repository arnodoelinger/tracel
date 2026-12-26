package com.tracel.engine.rollback.material.delivery

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.RollbackJobId

/**
 * One round of moving items for [job], or for its [undo]. What has to go is taken first,
 * and only then, if [gives], handed out.
 */
public data class Round(public val job: RollbackJobId, public val undo: Boolean, public val gives: Boolean)

/**
 * A player some job began to serve [atMillis]. Unless it is [done], a crash came in between.
 */
public class Handout(public val done: Boolean, public val atMillis: Long)

/**
 * Which players a job has served already, kept on disk.
 *
 * Containers are saved with the world and can be counted after a crash. Pockets cannot:
 * their owner may have gone on playing, or not be there at all.
 */
public interface Handouts {
    /**
     * [holder] is about to be served. Once this returns, a crash can no longer lose it.
     */
    public suspend fun begin(round: Round, holder: HolderId)

    /**
     * [holder] has been served, and that is on disk.
     */
    public suspend fun done(round: Round, holder: HolderId)

    /**
     * What is known about [holder], or `null` if their turn never came.
     */
    public suspend fun find(round: Round, holder: HolderId): Handout?
}
