package com.tracel.platform.mod.capture

import com.mojang.brigadier.context.CommandContext
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.capture.material.Stock
import com.tracel.platform.game.blame.cell
import com.tracel.platform.game.item.BlockStock
import com.tracel.platform.game.item.EntityStock
import com.tracel.platform.game.item.canCarry
import com.tracel.platform.game.item.cargoAt
import com.tracel.platform.mod.capture.items.*
import net.minecraft.commands.CommandSourceStack
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import java.util.function.Supplier
import com.tracel.engine.model.world.BlockPos as Cell

/**
 * What commands give and take: whoever they name is read before and after.
 */
internal object CommandItems {
    private val moving = setOf("give", "clear", "item", "loot", "data")

    // What to read once the command under way is over
    private var named: MutableMap<HolderId, () -> Unit>? = null

    /**
     * [command] of [source] runs.
     */
    @JvmStatic
    fun running(command: CommandContext<*>, source: Any, work: Supplier<Int>): Int {
        val words = command.nodes.map { it.node.name }
        if (ItemWatch.live == null || CommandRun.current == null || !words.moveItems()) return work.get()
        val before = named
        val mine = LinkedHashMap<HolderId, () -> Unit>()
        named = mine
        try {
            // A bare /clear is about whoever types it
            if (words.size == 1) (source as? CommandSourceStack)?.entity?.let(::names)
            return work.get()
        } finally {
            named = before
            for (read in mine.values) read()
        }
    }

    /**
     * The command is about [entity].
     */
    @JvmStatic
    fun names(entity: Entity) {
        val all = named ?: return
        val run = CommandRun.current ?: return
        val now = ItemWatch.at(entity.level()) ?: return
        if (entity is ServerPlayer) {
            val player = now.pockets(entity)
            if (HolderId.Player(entity.uuid) in all) return
            // Whatever drifted before is not this command's doing
            now.material.reads.reconcile(player, cause = CauseKind.NATURAL, anonymous = true)
            all[HolderId.Player(entity.uuid)] = { now.material.reads.reconcile(player, command = run) }
        } else if (entity.canCarry) read(now, EntityStock(entity), run) { entity.cell }
    }

    /**
     * The command is about the block [at].
     */
    @JvmStatic
    fun names(level: ServerLevel, at: BlockPos) {
        val run = CommandRun.current ?: return
        if (named == null || level.cargoAt(at) == null) return
        val stock = BlockStock(level, at.immutable())
        read(ItemWatch.at(level) ?: return, stock, run) { stock.cell }
    }

    private fun read(
        now: ItemCapture,
        stock: Stock,
        run: CommandRun,
        at: () -> Cell,
    ) {
        val all = named ?: return
        val holder = stock.holder
        if (holder in all) return
        now.material.opened(Deed(CauseKind.NATURAL, at = at()), holder, stock.totals())
        all[holder] = { now.material.reads.reconcile(Deed(run.cause, run.who, at()), holder, stock.totals()) }
    }

    private fun List<String>.moveItems() = firstOrNull() in moving && getOrNull(1) != "get"
}
