package com.tracel.platform.common.scrub

import com.tracel.api.history.HistoryQuery
import com.tracel.api.result.Result
import com.tracel.api.scrub.ScrubError
import com.tracel.api.scrub.Scrubbing
import com.tracel.platform.common.command.scrub.ScrubDesk
import com.tracel.platform.common.command.tree.Caller
import kotlinx.coroutines.Job

/**
 * [ScrubDesk] over the wheels of the players on this server.
 */
public class PlayerScrubs(private val scrubs: Scrubs, private val scrubbing: Scrubbing) : ScrubDesk {
    override suspend fun scrub(caller: Caller, query: HistoryQuery, progress: (Long) -> Unit): Result<Int, ScrubError> {
        val player = caller.uuid ?: return Result.Error(ScrubError.Offline)
        return scrubbing.scrub(player, query, progress)
    }

    override fun reading(caller: Caller, job: Job) {
        val player = caller.uuid ?: return
        scrubs.reading(player, job)
        job.invokeOnCompletion { scrubs.read(player, job) }
    }

    override fun stop(caller: Caller): Boolean {
        val player = caller.uuid ?: return false
        if (scrubs.cancelRead(player)) return true
        if (scrubs.of(player) == null) return false
        scrubs.end(player)
        return true
    }
}
