package com.tracel.platform.common.scrub

import com.tracel.platform.common.lifecycle.Part
import com.tracel.platform.common.server.Viewers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * The players who are scrubbing right now, one [Scrub] each,
 * and those still waiting for history to be read.
 */
public class Scrubs(private val viewers: Viewers, private val names: (UUID) -> String?) : Part {
    private val sessions = ConcurrentHashMap<UUID, Scrub>()
    private val reads = ConcurrentHashMap<UUID, Job>()

    /**
     * The scrub [player] is in, if any.
     */
    public fun of(player: UUID): Scrub? = sessions[player]

    /**
     * [job] is reading history for [player]; a read they had going before is called off.
     */
    internal fun reading(player: UUID, job: Job) {
        reads.put(player, job)?.cancel()
    }

    /**
     * [job] is done reading.
     */
    internal fun read(player: UUID, job: Job) {
        reads.remove(player, job)
    }

    /**
     * Calls off the read of [player], if there is one.
     */
    internal fun cancelRead(player: UUID): Boolean = reads.remove(player)?.also { it.cancel() } != null

    /**
     * Puts [player] into a scrub of [timeline], ending the one they were in. Says whether they were still there.
     *
     * Safe from any thread.
     */
    internal suspend fun begin(player: UUID, timeline: ScrubTimeline): Boolean {
        val begun = CompletableDeferred<Boolean>()
        val gone = {
            timeline.close()
            val _ = begun.complete(false)
        }
        val viewer = viewers[player]
        if (viewer == null) gone() else viewer.after(0, gone) {
            sessions.remove(player)?.end(restore = true)
            val scrub = Scrub(viewer, timeline, names)
            sessions[player] = scrub
            scrub.start()
            val _ = begun.complete(true)
        }
        return begun.await()
    }

    /**
     * Ends the scrub of [player], showing them the real world again.
     *
     * Safe from any thread.
     */
    public fun end(player: UUID) {
        val scrub = sessions.remove(player) ?: return
        viewers[player]?.after(0, gone = { scrub.end(restore = false) }) { scrub.end(restore = true) }
            ?: scrub.end(restore = false)
    }

    /**
     * Forgets the scrub of [player] who is gone or somewhere else: nothing to show back.
     */
    public fun drop(player: UUID) {
        reads.remove(player)?.cancel()
        sessions.remove(player)?.end(restore = false)
    }

    /**
     * Forgets every scrub, at shutdown.
     */
    public override suspend fun stop(): Unit = (sessions.keys + reads.keys).toList().forEach(::drop)
}
