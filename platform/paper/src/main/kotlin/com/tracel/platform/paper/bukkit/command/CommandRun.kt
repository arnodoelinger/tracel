package com.tracel.platform.paper.bukkit.command

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import org.bukkit.command.BlockCommandSender
import org.bukkit.command.CommandSender
import org.bukkit.entity.Entity
import org.bukkit.entity.Player

/**
 * Who is behind the vanilla command running on this thread.
 *
 * `/execute as` changes who runs it, not who asked for it: blame follows the sender.
 */
data class CommandRun(val who: HolderId?, val cause: CauseKind) {
    companion {
        private val running = ThreadLocal<CommandRun?>()

        val current: CommandRun? get() = running.get()

        fun of(sender: CommandSender): CommandRun = when (sender) {
            is Player -> CommandRun(HolderId.Player(sender.uniqueId), CauseKind.PLAYER_ACTION)
            is BlockCommandSender -> sender.block.let {
                CommandRun(HolderId.Block(BlockPos(WorldId(it.world.uid), it.x, it.y, it.z)), CauseKind.MACHINE)
            }
            is Entity -> CommandRun(HolderId.Entity(sender.uniqueId), CauseKind.MACHINE)
            else -> CommandRun(null, CauseKind.NATURAL)
        }

        fun <T> during(run: CommandRun, block: () -> T): T {
            val previous = running.get()
            running.set(run)
            return try {
                block()
            } finally {
                running.set(previous)
            }
        }
    }
}
