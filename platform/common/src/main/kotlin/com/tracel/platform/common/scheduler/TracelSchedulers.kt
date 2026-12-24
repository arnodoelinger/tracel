package com.tracel.platform.common.scheduler

import com.tracel.annotations.RunsOn
import com.tracel.engine.model.holder.HolderId
import kotlinx.coroutines.CoroutineDispatcher
import java.util.*

/**
 * Bridges [RunsOn]'s named thread contexts to real
 * [CoroutineDispatcher]s.
 */
public interface TracelSchedulers {
    /**
     * The region thread that currently owns [location].
     */
    public fun region(location: HolderId.Block): CoroutineDispatcher

    /**
     * Whichever thread currently owns [entity] — follows it across regions and teleports.
     */
    public fun entity(entity: UUID): CoroutineDispatcher

    public val global: CoroutineDispatcher

    public val async: CoroutineDispatcher

    public val storage: CoroutineDispatcher
}
