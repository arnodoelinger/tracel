package com.tracel.platform.common.command.developer

import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.rescueAll
import com.tracel.engine.store.admin.StoreAdmin
import com.tracel.engine.store.admin.StoreWorkbench
import com.tracel.platform.common.capture.CaptureQueues
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.util.text.send
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

private const val SETTLE_MILLIS = 10_000L

/**
 * What `/tracel developer` needs of a running `Tracel` to settle its store.
 */
public class DeveloperBench(
    private val scope: CoroutineScope,
    private val store: StoreAdmin,
    private val captures: CaptureQueues,
) {
    private val busy = AtomicBoolean(false)

    /**
     * Waits for the captures, then does [work] with the store and tells [caller] it is [done].
     */
    public fun run(caller: Caller, done: String, work: suspend StoreWorkbench.() -> Unit) {
        if (!busy.compareAndSet(false, true)) return caller.send("developer.busy")
        scope.launch {
            try {
                rescueAll({ caller.send("developer.failed", "reason" to it.messageOrName()) }) {
                    val _ = captures.flush()
                    store.capture.awaitApplied(SETTLE_MILLIS)
                    (store.workbench ?: error("This store has no workbench.")).work()
                    caller.send(done)
                }
            } finally {
                busy.set(false)
            }
        }
    }
}
