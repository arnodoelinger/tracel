package com.tracel.platform.common.capture.blame

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import java.util.*

/**
 * Who is behind the vanilla command running on this thread.
 *
 * `/execute as` changes who runs it, not who asked for it: blame follows the sender.
 */
public data class CommandRun(val who: HolderId?, val cause: CauseKind) {
    companion {
        private val running = ThreadLocal<CommandRun?>()

        public val current: CommandRun? get() = running.get()

        public fun byPlayer(player: UUID): CommandRun = CommandRun(HolderId.Player(player), CauseKind.PLAYER_ACTION)

        /**
         * A command block [at] this place.
         */
        public fun byBlock(at: BlockPos): CommandRun = CommandRun(HolderId.Block(at), CauseKind.MACHINE)

        public fun byEntity(entity: UUID): CommandRun = CommandRun(HolderId.Entity(entity), CauseKind.MACHINE)

        /**
         * The console, or something else nobody is behind.
         */
        public fun byNobody(): CommandRun = CommandRun(null, CauseKind.NATURAL)

        public fun <T> during(run: CommandRun, block: () -> T): T {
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
