package com.tracel.api.internal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.future
import java.util.concurrent.CompletableFuture

/**
 * [work] for callers with no coroutines: off the main thread, and called off when
 * the future is canceled.
 */
internal fun <T> async(work: suspend () -> T): CompletableFuture<T> =
    CoroutineScope(Dispatchers.Default).future { work() }
