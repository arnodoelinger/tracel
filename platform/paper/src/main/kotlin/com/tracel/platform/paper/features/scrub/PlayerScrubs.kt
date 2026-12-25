package com.tracel.platform.paper.features.scrub

import com.tracel.api.history.HistoryQuery
import com.tracel.api.result.Res
import com.tracel.api.scrub.ScrubError
import com.tracel.api.scrub.Scrubbing
import com.tracel.platform.common.command.scrub.ScrubDesk
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.paper.command.player
import kotlinx.coroutines.Job

/**
 * [ScrubDesk] over the wheels of the players on this server.
 */
internal class PlayerScrubs(private val scrubs: Scrubs, private val scrubbing: Scrubbing) : ScrubDesk {
    override suspend fun scrub(caller: Caller, query: HistoryQuery, progress: (Long) -> Unit): Res<Int, ScrubError> {
        val player = caller.player ?: return Res.Err(ScrubError.Offline)
        return scrubbing.scrub(player.uniqueId, query, progress)
    }

    override fun reading(caller: Caller, job: Job) {
        val player = caller.player ?: return
        scrubs.reading(player, job)
        job.invokeOnCompletion { scrubs.read(player, job) }
    }

    override fun stop(caller: Caller): Boolean {
        val player = caller.player ?: return false
        if (scrubs.cancelRead(player)) return true
        if (scrubs.of(player) == null) return false
        scrubs.end(player)
        return true
    }
}
