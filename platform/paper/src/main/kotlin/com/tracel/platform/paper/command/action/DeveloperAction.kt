package com.tracel.platform.paper.command.action

import com.tracel.engine.store.admin.StoreAdmin
import com.tracel.platform.common.failure.messageOrName
import com.tracel.platform.common.failure.rescueAll
import com.tracel.platform.paper.capture.CaptureQueues
import com.tracel.platform.paper.util.text.send
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.bukkit.command.CommandSender
import java.util.concurrent.atomic.AtomicBoolean

/**
 * `/tracel developer`: settling the store, to measure it beside another logger's.
 */
class DeveloperAction internal constructor(
    private val scope: CoroutineScope,
    private val store: StoreAdmin,
    private val captures: CaptureQueues,
) {
    private val busy = AtomicBoolean(false)

    /**
     * Waits for the captures, then merges and presses everything as if today were over.
     */
    fun press(sender: CommandSender) = run(sender) {
        flush()
        bench().press()
        sender.send("developer.pressed")
    }

    /**
     * Writes memory out and compacts every file.
     */
    fun compact(sender: CommandSender) = run(sender) {
        flush()
        bench().compact()
        sender.send("developer.compacted")
    }

    /**
     * Wait, press, compact: the state to measure.
     */
    fun settle(sender: CommandSender) = run(sender) {
        flush()
        bench().press()
        bench().compact()
        sender.send("developer.settled")
    }

    private fun run(sender: CommandSender, work: suspend () -> Unit) {
        if (!busy.compareAndSet(false, true)) {
            sender.send("developer.busy")
            return
        }
        scope.launch {
            try {
                rescueAll({ sender.send("developer.failed", "reason" to it.messageOrName()) }) { work() }
            } finally {
                busy.set(false)
            }
        }
    }

    private suspend fun flush() {
        val _ = captures.flush()
        store.capture.awaitApplied(10_000L)
    }

    private fun bench() = store.workbench ?: error("This store has no workbench.")
}
