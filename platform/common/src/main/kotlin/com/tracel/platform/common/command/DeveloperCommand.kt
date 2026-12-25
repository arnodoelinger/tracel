package com.tracel.platform.common.command

import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.store.admin.StoreWorkbench
import com.tracel.platform.common.command.developer.DeveloperDesk
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.util.text.send

/**
 * `/tracel developer`: settles the store, to measure it beside another logger's,
 * and stops or starts `Tracel`.
 */
public fun developerCommand(desk: DeveloperDesk): Branch = command("developer", Permission.DEVELOPER) {
    fun switch(caller: Caller, on: Boolean, before: String, after: String) {
        caller.send(before)
        desk.switch(on) { failure ->
            if (failure == null) caller.send(after)
            else caller.send("developer.failed", "reason" to failure.messageOrName())
        }
    }

    fun settling(word: String, done: String, work: suspend StoreWorkbench.() -> Unit) =
        word(word, "developer_$word", desk::running) { run { desk.settle(it.caller, done, work) } }

    // Merged and pressed as if today were over
    settling("press", "developer.pressed") { press() }
    settling("compact", "developer.compacted") { compact() }
    // The state to measure
    settling("settle", "developer.settled") { press(); compact() }
    word("stop", "developer_stop", desk::running) {
        run {
            switch(
                caller = it.caller,
                on = false,
                before = "developer.stopping",
                after = "developer.stopped",
            )
        }
    }
    word("start", "developer_start", { !desk.running }) {
        run {
            switch(
                caller = it.caller,
                on = true,
                before = "developer.starting",
                after = "developer.started",
            )
        }
    }
}
