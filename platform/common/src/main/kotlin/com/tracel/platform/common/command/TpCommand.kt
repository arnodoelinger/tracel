package com.tracel.platform.common.command

import com.tracel.api.world.BlockPlace
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Call
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.common.command.tree.Takes
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.tr
import java.util.*

/**
 * How a teleport went.
 */
public enum class Teleported {
    DONE,
    NO_WORLD,
    OUTSIDE_BORDER,
}

/**
 * `/tracel tp`: to the place of a line, by a click on it.
 *
 * [teleport] says how it went.
 */
public fun tpCommand(teleport: (caller: Caller, place: BlockPlace) -> Teleported): Branch = command("tp", Permission.LOOKUP) {
    argument("world", Takes.WORD) {
        argument("x", Takes.NUMBER) {
            argument("y", Takes.NUMBER) {
                argument("z", Takes.NUMBER) { run { tp(it, teleport) } }
            }
        }
    }
}

private fun tp(call: Call, teleport: (caller: Caller, place: BlockPlace) -> Teleported) {
    val caller = call.caller
    if (caller.uuid == null) return
    val world = runCatching { UUID.fromString(call.text("world")) }.getOrNull()
    val place = world?.let {
        BlockPlace(
            world = it,
            x = call.number("x"),
            y = call.number("y"),
            z = call.number("z"),
        )
    }
    val why = when (if (place == null) Teleported.NO_WORLD else teleport(caller, place)) {
        Teleported.DONE -> return
        Teleported.NO_WORLD -> "no_world"
        Teleported.OUTSIDE_BORDER -> "outside_border"
    }
    caller.failed("tp.failed", tr("tp.reason.$why"), tr("tp.hint.$why"))
}
