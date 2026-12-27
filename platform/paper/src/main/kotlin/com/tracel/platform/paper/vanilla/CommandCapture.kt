package com.tracel.platform.paper.vanilla

import com.mojang.brigadier.Command
import com.mojang.brigadier.context.CommandContext
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.entity.EntityChange
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.capture.items.HullCapture
import com.tracel.platform.common.capture.material.MaterialCapture
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.game.entity.logsWorldShape
import com.tracel.platform.game.item.cargo
import com.tracel.platform.game.item.totals
import com.tracel.platform.paper.capture.PaperCaptures
import com.tracel.platform.paper.capture.ShapeCapture
import com.tracel.platform.paper.capture.at
import com.tracel.platform.paper.listener.support.TrackedDrops
import com.tracel.platform.paper.server.block.toBlockPos
import com.tracel.platform.paper.server.block.toShape
import com.tracel.platform.paper.server.entity.toBlockPos
import com.tracel.platform.paper.server.entity.toHolderId
import com.tracel.platform.paper.server.entity.toShape
import com.tracel.platform.paper.server.handle
import com.tracel.platform.paper.server.items.hull
import com.tracel.platform.paper.server.items.pockets
import com.tracel.platform.paper.server.items.toHolderId
import com.tracel.platform.paper.server.ownsChunkAt
import com.tracel.platform.paper.unseen.AreaDiff
import io.papermc.paper.command.brigadier.CommandSourceStack
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.Container
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.inventory.InventoryHolder
import org.bukkit.util.BlockVector
import org.bukkit.util.BoundingBox

/**
 * What vanilla commands do without an event, read around the command itself.
 */
internal class CommandCapture(
    private val logging: LoggingSettings,
    private val selfManagedWorld: SelfManagedWorldGuard,
    private val pending: PaperCaptures,
    private val shape: ShapeCapture,
    private val material: MaterialCapture,
    private val hulls: HullCapture,
    private val drops: TrackedDrops,
) {

    fun around(
        command: VanillaCommand,
        context: CommandContext<CommandSourceStack>,
        original: Command<CommandSourceStack>,
    ): Int {
        if (selfManagedWorld.isRestoring) return original.run(context)
        val run = context.source.sender.commandRun()
        val after = runCatching { before(command, context, run) }.onFailure(Telemetry::error).getOrDefault(emptyList())
        val result = CommandRun.during(run) { original.run(context) }
        for (step in after) runCatching { step(result) }.onFailure(Telemetry::error)
        return result
    }

    private fun before(
        command: VanillaCommand,
        context: CommandContext<CommandSourceStack>,
        run: CommandRun,
    ): List<(Int) -> Unit> = when (command) {
        VanillaCommand.SETBLOCK -> listOfNotNull(cell(context, run, "pos"))
        VanillaCommand.FILL -> listOfNotNull(filled(context, run))
        VanillaCommand.CLONE -> cloned(context, run)
        VanillaCommand.DATA -> when {
            context.writesInto("block") -> written(context, run, "targetPos", "target")
            context.writesInto("entity") -> listOfNotNull(mobs(context, run, "target"))
            else -> emptyList()
        }
        VanillaCommand.ITEM -> when {
            context.writesInto("block") -> written(context, run, "pos", "target")
            else -> listOfNotNull(handed(context, run, "targets", "target"), mobs(context, run, "targets", "target"))
        }
        VanillaCommand.LOOT -> listOfNotNull(
            stock(context, run, "targetPos"),
            handed(context, run, "players"),
            handed(context, run, "entities"),
            mobs(context, run, "entities"),
        )
        VanillaCommand.GIVE, VanillaCommand.CLEAR -> listOfNotNull(handed(context, run, "targets"))
        VanillaCommand.KILL -> {
            killed(context, run)
            emptyList()
        }
        VanillaCommand.PLACE -> listOfNotNull(placed(context, run))
        // Blame is all they need, the events do the rest
        VanillaCommand.SUMMON, VanillaCommand.DAMAGE,
        VanillaCommand.KICK, VanillaCommand.BAN, VanillaCommand.BAN_IP, VanillaCommand.WHITELIST -> emptyList()
    }

    // item replace block ... and data merge entity ...: the third word says what is written
    private fun CommandContext<CommandSourceStack>.writesInto(kind: String): Boolean =
        nodes.getOrNull(2)?.node?.name == kind

    private fun written(context: CommandContext<CommandSourceStack>, run: CommandRun, vararg names: String) =
        listOfNotNull(cell(context, run, *names), stock(context, run, *names))

    private fun filled(context: CommandContext<CommandSourceStack>, run: CommandRun): ((Int) -> Unit)? {
        val world = context.source.location.world
        val from = context.blockPos("from") ?: return null
        val to = context.blockPos("to") ?: return null
        val box = fillBox(from, to, world.blockModificationLimit()) ?: return null
        return region(world, box, run)
    }

    private fun cloned(context: CommandContext<CommandSourceStack>, run: CommandRun): List<(Int) -> Unit> {
        val source = context.world("sourceDimension") ?: return emptyList()
        val target = context.world("targetDimension") ?: return emptyList()
        val begin = context.blockPos("begin") ?: return emptyList()
        val end = context.blockPos("end") ?: return emptyList()
        val destination = context.blockPos("destination") ?: return emptyList()
        val limit = target.blockModificationLimit()
        val box = cloneDestBox(begin, end, destination, limit) ?: return emptyList()
        return listOfNotNull(
            region(target, box, run),
            // A move empties the source too
            fillBox(begin, end, limit)?.takeIf { context.has("move") }?.let { region(source, it, run) },
        )
    }

    private fun cell(context: CommandContext<CommandSourceStack>, run: CommandRun, vararg names: String): ((Int) -> Unit)? {
        val pos = context.blockPos(*names) ?: return null
        return region(context.source.location.world, blockBox(pos, pos), run)
    }

    private fun region(world: World, box: BoundingBox, run: CommandRun): ((Int) -> Unit)? {
        if (!logging.at(world).blocks) return null
        val blocks = ArrayList<Block>()
        for (x in box.xBlocks()) for (z in box.zBlocks()) {
            if (!world.isChunkLoaded(x shr 4, z shr 4) || !ownsChunkAt(world, x, z)) continue
            for (y in box.yBlocks()) if (y in world.minHeight..<world.maxHeight) blocks += world.getBlockAt(x, y, z)
        }
        if (blocks.isEmpty()) return null
        val epochMillis = System.currentTimeMillis()
        val shapes = blocks.map { it.toShape() }
        return {
            shape.edits(
                ActionKind.BLOCK_CHANGE, run.cause, run.who, WorldId(world.uid),
                blocks.mapIndexed { i, block -> BlockEdit(block.toBlockPos(), shapes[i], block.toShape()) },
                epochMillis,
            )
        }
    }

    private fun stock(context: CommandContext<CommandSourceStack>, run: CommandRun, vararg names: String): ((Int) -> Unit)? {
        val world = context.source.location.world
        if (!logging.at(world).items) return null
        val pos = context.blockPos(*names) ?: return null
        if (!world.isChunkLoaded(pos.blockX shr 4, pos.blockZ shr 4) || !ownsChunkAt(world, pos.blockX, pos.blockZ)) return null
        val block = world.getBlockAt(pos.blockX, pos.blockY, pos.blockZ)
        val inventory = (block.getState(false) as? Container)?.inventory ?: return null
        val holder = inventory.toHolderId() ?: return null
        material.opened(Deed(CauseKind.NATURAL, at = block.toBlockPos()), holder, inventory.handle.cargo().stacks().totals())
        return { material.reads.reconcile(Deed(run.cause, run.who, block.toBlockPos()), holder, inventory.handle.cargo().stacks().totals()) }
    }

    /**
     * Players among [names] get their inventories read around the command. No such argument means whoever runs it.
     */
    private fun handed(
        context: CommandContext<CommandSourceStack>,
        run: CommandRun,
        vararg names: String,
    ): ((Int) -> Unit)? {
        val targets = context.entities(*names)
            ?: listOfNotNull(context.source.executor.takeIf { context.nodes.size == 1 })
        val players = targets.filterIsInstance<Player>().filter { logging.at(it.world).items }.ifEmpty { return null }
        // Whatever drifted before is not this command's doing
        for (player in players) {
            if (ownsChunkAt(player.toBlockPos())) {
                material.reads.reconcile(player.pockets(pending), cause = CauseKind.NATURAL, anonymous = true)
            }
        }
        return { _ ->
            for (player in players) {
                val read = { material.reads.reconcile(player.pockets(pending), command = run) }
                if (ownsChunkAt(player.toBlockPos())) read() else pending.later(player, work = read)
            }
        }
    }

    /**
     * Entities other than players among [names]: how they look and what they carry.
     */
    private fun mobs(
        context: CommandContext<CommandSourceStack>,
        run: CommandRun,
        vararg names: String,
    ): ((Int) -> Unit)? {
        val mobs = context.entities(*names).orEmpty()
            .filter { it !is Player && ownsChunkAt(it.toBlockPos()) }
            .ifEmpty { return null }
        val epochMillis = System.currentTimeMillis()
        val shapes = mobs.map { if (logging.at(it.world).entities && it.handle.logsWorldShape) it.toShape() else null }
        for (mob in mobs) {
            if (!logging.at(mob.world).items) continue
            material.opened(
                deed = Deed(CauseKind.NATURAL, at = mob.toBlockPos()),
                holder = mob.toHolderId(),
                totals = mob.handle.cargo.totals(),
            )
        }
        return { _ ->
            mobs.forEachIndexed { i, mob ->
                if (logging.at(mob.world).items) {
                    val carried = mob.handle.cargo.totals()
                    material.reads.reconcile(Deed(run.cause, run.who, mob.toBlockPos()), mob.toHolderId(), carried)
                }
                val before = shapes[i] ?: return@forEachIndexed
                val after = mob.toShape()
                if (before != after) {
                    shape.entity(
                        EntityChange(
                            ActionKind.ENTITY_CHANGE, run.cause, run.who, epochMillis,
                            mob.toBlockPos(), mob.uniqueId, before, after,
                        )
                    )
                }
            }
        }
    }

    /**
     * What `/place` builds is known only once it stands: the chunks around it are compared.
     */
    private fun placed(context: CommandContext<CommandSourceStack>, run: CommandRun): ((Int) -> Unit)? {
        val at = context.source.location
        if (!logging.at(at.world).blocks) return null
        val pos = context.blockPos("pos", "position") ?: BlockVector(at.blockX, at.blockY, at.blockZ)
        // Chunks a feature, a template and a whole structure can reach
        val radius = when {
            context.has("feature") -> 3
            context.has("template") -> 4
            else -> 8
        }
        val epochMillis = System.currentTimeMillis()
        val changed = AreaDiff.of(at.world, pos.blockX shr 4, pos.blockZ shr 4, radius)
        return { _ ->
            shape.edits(ActionKind.BLOCK_CHANGE, run.cause, run.who, WorldId(at.world.uid), changed(), epochMillis)
        }
    }

    // Cargo goes before the entity does
    private fun killed(context: CommandContext<CommandSourceStack>, run: CommandRun) {
        val targets: List<Entity> = context.entities("targets") ?: listOfNotNull(context.source.executor)
        val epochMillis = System.currentTimeMillis()
        for (target in targets) {
            if (target is LivingEntity || target !is InventoryHolder || !ownsChunkAt(target.toBlockPos())) continue
            if (!logging.at(target.world).entities) continue
            hulls.unloaded(target.hull(pending, drops), Deed(CauseKind.ENTITY_ACTION, run.who, millis = epochMillis))
        }
    }
}
