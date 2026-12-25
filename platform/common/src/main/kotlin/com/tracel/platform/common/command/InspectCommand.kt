package com.tracel.platform.common.command

import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.util.text.send

/**
 * `/tracel inspect`: clicks that ask what happened to a block.
 *
 * [toggle] switches them for a player and says whether they are on.
 */
public fun inspectCommand(toggle: (Caller) -> Boolean): Branch = command("inspect", Permission.INSPECT) {
    run { call ->
        val caller = call.caller
        val key = when {
            caller.uuid == null -> "inspect.players_only"
            toggle(caller) -> "inspect.on"
            else -> "inspect.off"
        }
        caller.send(key)
    }
}
