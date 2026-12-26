package com.tracel.platform.paper.integration.worldedit

import com.sk89q.worldedit.EditSession
import com.sk89q.worldedit.WorldEdit
import com.sk89q.worldedit.WorldEditException
import com.sk89q.worldedit.event.extent.EditSessionEvent
import com.sk89q.worldedit.extent.AbstractDelegateExtent
import com.sk89q.worldedit.extent.Extent
import com.sk89q.worldedit.function.mask.Mask
import com.sk89q.worldedit.function.pattern.Pattern
import com.sk89q.worldedit.math.BlockVector3
import com.sk89q.worldedit.regions.Region
import com.sk89q.worldedit.util.eventbus.Subscribe
import com.sk89q.worldedit.world.block.BaseBlock
import com.sk89q.worldedit.world.block.BlockStateHolder
import com.sk89q.worldedit.world.block.BlockType
import com.tracel.engine.capture.Deed
import com.tracel.engine.common.io.failed
import com.tracel.engine.common.io.orLog
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.capture.EditBuffer
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.material.MaterialCapture
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.util.runtime.Tried
import com.tracel.platform.common.util.runtime.Warnings
import com.tracel.platform.paper.bukkit.bridge.block.mayHaveTile
import com.tracel.platform.paper.bukkit.bridge.block.toHolderId
import com.tracel.platform.paper.bukkit.bridge.block.toShape
import com.tracel.platform.paper.bukkit.ledger.cargoSlots
import com.tracel.platform.paper.bukkit.ledger.cargoTotals
import com.tracel.platform.paper.bukkit.ledger.holdsAnything
import com.tracel.platform.paper.bukkit.world.at
import com.tracel.platform.paper.bukkit.world.ownsChunkAt
import com.tracel.platform.paper.capture.ShapeCapture
import com.tracel.platform.paper.capture.items.layout
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import org.bukkit.Bukkit
import org.bukkit.World
import org.bukkit.plugin.Plugin
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.logging.Level
import java.util.logging.Logger
import com.sk89q.worldedit.world.World as WeWorld

private val logger = Logger.getLogger("WorldEditHook")

private const val IDLE_NANOS = 200_000_000L

private const val SWEEP_MILLIS = 100L

private const val MAX_BATCH = 4_000

/**
 * Logs what players do with `WorldEdit` and `FAWE`.
 *
 * Neither fires a `Bukkit` event for the blocks it writes, so the log has to stand inside their edit
 * machinery.
 *
 * Only edits by players are logged. Sessions with no actor or a console one are plugins doing
 * their own work (an arena reset, a generator), which are not anybody's history.
 */
internal class WorldEditHook(
    private val plugin: Plugin,
    private val logging: LoggingSettings,
    private val pending: PendingCaptures,
    private val shape: ShapeCapture,
    private val material: MaterialCapture,
) : AutoCloseable {
    private val live = ConcurrentHashMap.newKeySet<LoggingExtent>()
    private val tiles = ConcurrentHashMap<BlockType, Boolean>()
    private val fawe = Bukkit.getPluginManager().isPluginEnabled(WorldEditSupport.FAWE)
    private var sweeper: ScheduledTask? = null

    /**
     * Subscribes to the event bus and starts looking for sessions that went quiet.
     */
    fun register() {
        WorldEdit.getInstance().eventBus.register(this)
        sweeper = Bukkit.getAsyncScheduler().runAtFixedRate(
            plugin,
            { sweep() },
            SWEEP_MILLIS,
            SWEEP_MILLIS,
            TimeUnit.MILLISECONDS,
        )
    }

    /**
     * `WorldEdit` calls this once per stage of every edit session; only the one nearest the world matters.
     */
    @Subscribe
    fun onEditSession(event: EditSessionEvent) {
        if (event.stage != EditSession.Stage.BEFORE_CHANGE) return
        try {
            val actor = event.actor ?: return
            if (!actor.isPlayer) return
            val world = event.world ?: return
            val bukkitWorld = Bukkit.getWorld(world.name) ?: return
            if (logging.at(bukkitWorld).let { !it.blocks || !it.worldEdit }) return
            val extent = event.extent
            if (fawe && extent !is WeWorld) {
                FaweLogging.attach(extent, shape, WorldId(bukkitWorld.uid), actor.uniqueId)
            } else {
                event.extent = LoggingExtent(extent, bukkitWorld, actor.uniqueId)
            }
        } catch (failure: Throwable) {
            Warnings.once(logger, "wrap") { "WorldEdit session could not be logged ($failure)." }
            logger.failed("WorldEdit session not hooked", failure, level = Level.FINE)
        }
    }

    override fun close() {
        sweeper?.cancel()
        sweeper = null
        runCatching { WorldEdit.getInstance().eventBus.unregister(this) }.orLog(Tried.HOOK)
        for (session in live.toList()) session.flush()
        live.clear()
    }

    private fun sweep() {
        val now = System.nanoTime()
        for (session in live) session.flushIfIdle(now)
    }

    private class Before(val shape: BlockShape, val cargo: Cargo? = null)

    private class Cargo(val holder: HolderId, val totals: Map<ItemKey, Long>)

    private inner class LoggingExtent(
        extent: Extent,
        private val world: World,
        player: UUID,
    ) : AbstractDelegateExtent(extent), Extent {
        private val worldId = WorldId(world.uid)
        private val by = HolderId.Player(player)
        private val buffer = EditBuffer(worldId)
        private val lock = Any()
        private var ticket = 0L
        private var since = 0L
        private var lastWrite = 0L

        @Throws(WorldEditException::class)
        override fun <T : BlockStateHolder<T>> setBlock(position: BlockVector3, block: T): Boolean =
            logged(position.x(), position.y(), position.z(), block, position) {
                super<AbstractDelegateExtent>.setBlock(
                    position,
                    block
                )
            }

        @Throws(WorldEditException::class)
        override fun <B : BlockStateHolder<B>> setBlock(x: Int, y: Int, z: Int, block: B): Boolean =
            logged(x, y, z, block, null) { super<AbstractDelegateExtent>.setBlock(x, y, z, block) }

        // region FAWE

        @Throws(WorldEditException::class)
        override fun <B : BlockStateHolder<B>> setBlocks(region: Region, block: B): Int =
            super<Extent>.setBlocks(region, block)

        @Throws(WorldEditException::class)
        override fun setBlocks(region: Region, pattern: Pattern): Int =
            super<Extent>.setBlocks(region, pattern)

        override fun setBlocks(vset: MutableSet<BlockVector3>, pattern: Pattern): Int =
            super<Extent>.setBlocks(vset, pattern)

        @Throws(WorldEditException::class)
        override fun <B : BlockStateHolder<B>> replaceBlocks(
            region: Region,
            filter: MutableSet<BaseBlock>?,
            replacement: B
        ): Int =
            super<Extent>.replaceBlocks(region, filter, replacement)

        @Throws(WorldEditException::class)
        override fun replaceBlocks(region: Region, filter: MutableSet<BaseBlock>?, pattern: Pattern): Int =
            super<Extent>.replaceBlocks(region, filter, pattern)

        @Throws(WorldEditException::class)
        override fun replaceBlocks(region: Region, mask: Mask, pattern: Pattern): Int =
            super<Extent>.replaceBlocks(region, mask, pattern)

        // endregion

        private inline fun logged(
            x: Int,
            y: Int,
            z: Int,
            block: BlockStateHolder<*>,
            at: BlockVector3?,
            write: () -> Boolean,
        ): Boolean {
            val before = try {
                before(at ?: BlockVector3.at(x, y, z), x, y, z)
            } catch (failure: Throwable) {
                Warnings.once(logger, "before") { "A block WorldEdit is about to change could not be read ($failure)." }
                null
            }
            val changed = write()
            if (!changed || before == null) return changed
            try {
                note(x, y, z, before, logShape(block.toImmutableState()))
            } catch (failure: Throwable) {
                Warnings.once(logger, "note") { "WorldEdit change could not be logged ($failure)." }
            }
            return true
        }

        private fun before(position: BlockVector3, x: Int, y: Int, z: Int): Before {
            val state = getBlock(position)
            if (!ownsChunkAt(world, x, z)) {
                Warnings.once(logger, "async") {
                    "An edit is being made off the server's region threads, as FAWE does. " +
                            "Signs, banners and other tile entities it replaces are logged without their details, " +
                            "and containers it replaces without their contents."
                }
                return Before(logShape(state))
            }
            val block = world.getBlockAt(x, y, z)
            if (!tiles.getOrPut(state.blockType) { block.mayHaveTile() }) return Before(logShape(state))

            val slots = block.cargoSlots()
            val cargo = if (slots != null && slots.holdsAnything()) {
                val holder = block.toHolderId()
                material.layouts.capture(holder, slots.layout())
                block.cargoTotals()?.takeIf { it.isNotEmpty() }?.let { Cargo(holder, it) }
            } else {
                null
            }
            return Before(block.toShape(), cargo)
        }

        private fun note(x: Int, y: Int, z: Int, before: Before, after: BlockShape) {
            if (before.cargo != null && before.shape.data != after.data) {
                material.destroyed(
                    deed = Deed(CauseKind.PLAYER_ACTION, by, BlockPos(worldId, x, y, z)),
                    holder = before.cargo.holder,
                    present = before.cargo.totals,
                )
            }
            val full: Boolean
            synchronized(lock) {
                if (buffer.note(x, y, z, before.shape, after)) {
                    ticket = pending.owed()
                    since = System.currentTimeMillis()
                    live += this
                }
                lastWrite = System.nanoTime()
                full = buffer.size >= MAX_BATCH
            }
            if (full) flush()
        }

        fun flushIfIdle(now: Long) {
            val idle = synchronized(lock) { buffer.size > 0 && now - lastWrite >= IDLE_NANOS }
            if (idle) flush()
        }

        fun flush() {
            val batch: Map<ActionKind, List<BlockEdit>>
            val owed: Long
            val at: Long
            synchronized(lock) {
                if (buffer.size == 0) return
                batch = buffer.drain()
                owed = ticket
                at = since
                live -= this
            }
            try {
                for ([action, edits] in batch) {
                    shape.edits(action, CauseKind.PLAYER_ACTION, by, worldId, edits, at)
                }
            } finally {
                pending.done(owed)
            }
        }
    }
}
