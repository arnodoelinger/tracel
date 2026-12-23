package com.tracel.platform.common.lifecycle

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin

/**
 * Everything running in [scope]: called off at the end, and waited for.
 */
public class Background(private val scope: CoroutineScope) : Part {
    override suspend fun stop() {
        scope.coroutineContext[Job]?.cancelAndJoin()
    }
}
