package com.tracel.platform.common.command.scrub

import com.tracel.api.history.HistoryQuery
import com.tracel.api.result.Result
import com.tracel.api.scrub.ScrubError
import com.tracel.platform.common.command.tree.Caller
import kotlinx.coroutines.Job

/**
 * The scrubbing of a platform.
 */
public interface ScrubDesk {
    /**
     * Reads what [query] finds and hands the wheel over to [caller].
     */
    public suspend fun scrub(caller: Caller, query: HistoryQuery, progress: (Long) -> Unit): Result<Int, ScrubError>

    /**
     * Keeps [job], which reads for [caller], until it is over: [stop] cancels it.
     */
    public fun reading(caller: Caller, job: Job)

    /**
     * Ends whatever [caller] scrubs or reads.
     *
     * Says whether there was anything.
     */
    public fun stop(caller: Caller): Boolean
}
