package com.tracel.platform.paper.bukkit.rollback.structure

import com.tracel.engine.rollback.SharedSink
import com.tracel.engine.rollback.structure.NOTHING_TO_HANG_ON
import com.tracel.engine.rollback.structure.group.BlockPlacer
import com.tracel.engine.rollback.structure.group.GroupLayout
import com.tracel.engine.rollback.structure.group.WrittenSteps
import com.tracel.engine.rollback.structure.group.layoutOf
import com.tracel.engine.rollback.structure.group.spawnOrder
import com.tracel.model.rollback.BlockOutcome.Applied
import com.tracel.model.rollback.BlockOutcome.AsPlanned
import com.tracel.model.rollback.BlockOutcome.Refused
import com.tracel.model.rollback.BlockOutcome.Unchanged
import com.tracel.model.rollback.Despawn
import com.tracel.model.rollback.Joined
import com.tracel.model.rollback.PackedBlocks
import com.tracel.model.rollback.SkippedStep
import com.tracel.model.rollback.StructureReport
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.eachBlock
import com.tracel.model.rollback.loose
import com.tracel.model.rollback.packed
import com.tracel.model.rollback.parts
import com.tracel.model.world.BlockPos
import com.tracel.model.world.block.BlockShape
import com.tracel.model.world.entity.EntityShape
import com.tracel.platform.common.failure.messageOrName
import com.tracel.platform.common.failure.orLog
import com.tracel.platform.common.geometry.chunkKey
import com.tracel.platform.common.geometry.chunkKeyX
import com.tracel.platform.common.geometry.chunkKeyZ
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.bukkit.bridge.block.applyTo
import com.tracel.platform.paper.bukkit.bridge.block.toShape
import com.tracel.platform.paper.bukkit.bridge.entity.remember
import com.tracel.platform.paper.bukkit.bridge.entity.spawnInto
import com.tracel.platform.paper.bukkit.bridge.entity.toBlockPos
import com.tracel.platform.paper.bukkit.bridge.entity.toShape
import com.tracel.platform.paper.bukkit.rollback.structure.block.*
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.*
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.ShapeFacts
import com.tracel.platform.paper.bukkit.rollback.structure.block.write.apply
import com.tracel.platform.paper.bukkit.rollback.structure.block.write.place
import com.tracel.platform.paper.bukkit.rollback.structure.block.write.placePlain
import com.tracel.platform.paper.bukkit.rollback.structure.entity.despawn
import com.tracel.platform.paper.bukkit.rollback.structure.fluid.fixSnowyGround
import com.tracel.platform.paper.bukkit.rollback.structure.group.extinguish
import com.tracel.platform.paper.bukkit.rollback.structure.group.linkedAsRecorded
import com.tracel.platform.paper.bukkit.rollback.structure.group.reattachLater
import com.tracel.platform.paper.bukkit.rollback.structure.group.unpairOrphanedChests
import com.tracel.platform.paper.bukkit.rollback.structure.region.dispatchAt
import com.tracel.platform.paper.cartridges.common.AIR
import com.tracel.platform.paper.rollback.StructureRestorer
import com.tracel.platform.paper.services.monitoring.CLOCK_EVERY
import com.tracel.platform.paper.services.monitoring.ENTITY_WEIGHT
import com.tracel.platform.paper.services.monitoring.NBT_WEIGHT
import com.tracel.platform.paper.services.monitoring.Throttle
import com.tracel.platform.paper.util.runtime.Tried
import kotlinx.coroutines.CancellationException
import org.bukkit.Bukkit
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.entity.Entity
import java.util.*

/**
 * One group of structure steps being applied, a slice of a tick at a time.
 *
 * Holds what the group has done so far: [applied] and [skipped] for the report,
 * which chunks this region owns right now, and the paste in flight.
 *
 * Order is decided in the engine; this does each step where it stands.
 */
internal class StructureRun(
    private val restorer: StructureRestorer,
    private val throttle: Throttle,
    private val world: World,
    private val steps: List<StructureStep>,
    private val force: Boolean,
    private val keepCargoFor: Set<UUID>,
    private val ledgerCargoFor: Set<UUID>,
    private val ledgerHeldBy: Set<UUID>,
    private val dumpHeldCargo: Boolean,
    private val driftOnly: Boolean,
    private val deferred: SharedSink<StructureStep>,
) {
    private val services get() = restorer.services
    private val skipped = mutableListOf<SkippedStep>()
    private val applied = WrittenSteps()
    private val chunks = HashSet<Long>()
    private val owned = HashMap<Long, Boolean>()
    private val gone = HashSet<UUID>()
    private var overwritten = 0
    private var lastKey = Long.MIN_VALUE
    private var lastOwned = false
    private var paste: PalettePaste? = null
    private lateinit var layout: GroupLayout

    suspend fun run(): StructureReport {
        collectChunks()
        with(restorer) { loadChunks(world, chunks, throttle) { hop() } }
        layout = layoutOf(steps, ShapeFacts) { if (throttle.spent()) hop() }
        val spawns = spawnOrder(layout.spawns) { entityCheckpoint() }

        despawnFirst()
        if (layout.anyGravity) removeFalling(layout.blocks)
        skipHangings()

        paste = PalettePaste.tryOpen(world)
        paste?.bind()
        try {
            val waiting = placer().place(layout)
            for ((at) in waiting) skipped += SkippedStep(at, NOTHING_TO_HANG_ON)
            putOutFires(waiting.mapTo(HashSet()) { it.at })
            unpairOrphanedChests(world, applied.all()) { if (throttle.spent()) blockHop() }
            sweepAgain()
            finishPaste()
        } finally {
            paste?.close()
        }

        spawn(spawns)
        flush()
        return StructureReport(applied.all(), skipped, overwritten)
    }

    private fun ownsKey(key: Long): Boolean {
        if (key == lastKey) return lastOwned
        val answer = owned.getOrPut(key) {
            runCatching { Bukkit.isOwnedByCurrentRegion(world, chunkKeyX(key), chunkKeyZ(key)) }.getOrDefault(false)
        }
        lastKey = key
        lastOwned = answer
        return answer
    }

    private fun owns(at: BlockPos): Boolean = ownsKey(chunkKey(at.x, at.z))

    private fun flush() {
        services.listeners.selfManagedWorld.wrote(applied.fresh())
    }

    private suspend fun hop() {
        flush()
        throttle.nextTick()
        owned.clear()
        lastKey = Long.MIN_VALUE
    }

    private suspend fun entityCheckpoint() {
        if (throttle.spent(ENTITY_WEIGHT)) hop()
    }

    private suspend fun blockHop() {
        paste?.pause()
        hop()
        paste?.resume()
    }

    // Warning: a lambda in its place would cost an object for every block
    private suspend fun pace(weight: Int) {
        if (throttle.spent(weight)) blockHop()
    }

    // A block with NBT costs more than a plain one
    private fun weight(target: BlockShape, expected: BlockShape): Int =
        if (target.extras != null || expected.extras != null) NBT_WEIGHT else 1

    // Folia already owns this region.
    // Steps come chunk by chunk, so a key is only boxed when the chunk changes.
    private suspend fun collectChunks() {
        for (tile in steps.packed()) chunks += chunkKey(tile.x(0), tile.z(0))
        var lastChunk = Long.MIN_VALUE
        for (step in steps.loose()) {
            if (throttle.spent()) hop()
            (val x, val z) = with(restorer) { dispatchAt(step) }
            val key = chunkKey(x, z)
            if (key != lastChunk) {
                chunks += key
                lastChunk = key
            }
        }
    }

    private suspend fun despawnFirst() {
        for (step in layout.removals) {
            entityCheckpoint()
            if (!owns(with(restorer) { dispatchAt(step) })) {
                deferred += step
                continue
            }
            when (val outcome = restorer.despawn(world, step, ledgerCargoFor, ledgerHeldBy)) {
                is Despawn.Removed -> {
                    gone += outcome.uuid
                    applied += step
                }
                // Already gone; not an undo target
                Despawn.Absent -> Unit
                is Despawn.Refused -> skipped += SkippedStep(step.at, outcome.reason)
            }
        }
    }

    private suspend fun removeFalling(blocks: List<StructureStep.SetBlock>) {
        for (falling in overlappingFalling(world, blocks) { entityCheckpoint() }) {
            if (!gone.add(falling.uniqueId)) continue
            falling.dropItem = false

            // Paper still drops unless cancel is set too
            runCatching { falling.cancelDrop = true }.orLog(Tried.ENTITY)
            applied += StructureStep.RemoveEntity(falling.toBlockPos(), falling.uniqueId, falling.toShape())
            falling.remove()
        }
    }

    private suspend fun skipHangings() {
        if (!layout.anySolid) return
        val hangings = hangingCells(world, chunks, gone) { entityCheckpoint() }
        if (hangings.isEmpty()) return
        val [rest, blocked] = layout.withoutHangingIn(hangings, ShapeFacts) { if (throttle.spent()) hop() }
        layout = rest
        for (step in blocked) skipped += SkippedStep(step.at, "a painting or item frame hangs in this cell")
    }

    private fun placer() = BlockPlacer(
        owns = ::owns,
        unsupported = { (val at, val target) -> target.unsupportedAt(world, at) },
        write = ::write,
        paste = ::pasted,
        weigh = ::weight,
        pace = ::pace,
        deferred = deferred,
    )

    // The usual block, written as planned without a step made for it
    private fun pasted(tile: PackedBlocks, index: Int): Boolean {
        val open = paste ?: return false
        val x = tile.x(index)
        val z = tile.z(index)
        if (!ownsKey(chunkKey(x, z))) return false
        val done = runCatching {
            open.placePlain(
                x = x,
                y = tile.y(index),
                z = z,
                target = tile.target(index),
                expected = tile.expected(index),
            )
        }.getOrNull()
        if (done == PalettePaste.Fast.WRITTEN) applied.add(tile, index)
        return done == PalettePaste.Fast.WRITTEN || done == PalettePaste.Fast.UNCHANGED
    }

    private fun write(step: StructureStep.SetBlock) {
        if (!owns(step.at)) {
            deferred += step
            return
        }
        val outcome = try {
            paste?.place(step, force, driftOnly) ?: run {
                val block = world.blockAt(step.at)
                val forced = force && (!driftOnly || block.drifted(step.expected))
                restorer.apply(block, step, forced, dumpHeldCargo)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            skipped += SkippedStep(step.at, "failed: ${failure.messageOrName()}")
            return
        }
        when (outcome) {
            AsPlanned -> applied += step

            is Applied -> {
                applied += outcome.step
                if (outcome.differed) overwritten++
            }

            is Refused -> skipped += SkippedStep(step.at, outcome.reason)

            Unchanged -> Unit
        }
    }

    // What was written over a fire the world had, and a fire left standing above, goes out
    private suspend fun putOutFires(unwritten: Set<BlockPos>) {
        var plannedMap: Map<BlockPos, StructureStep.SetBlock>? = null

        // Built when the first fire turns up, and only as fast as the tick allows
        suspend fun planned(): Lazy<Map<BlockPos, StructureStep.SetBlock>> {
            plannedMap?.let { return lazyOf(it) }
            val built = HashMap<BlockPos, StructureStep.SetBlock>(layout.blocks.size * 2)
            for (step in layout.blocks) {
                if (throttle.spent()) blockHop()
                built[step.at] = step
            }
            plannedMap = built
            return lazyOf(built)
        }
        for (list in arrayOf(layout.standalone, layout.attached, layout.gravity)) list.eachBlock { id, x, y, z, target, _ ->
            if (throttle.spent()) blockHop()
            if (!ownsKey(chunkKey(x, z))) return@eachBlock
            val open = paste
            if (open != null && open.fireFreeAround(x, y, z)) return@eachBlock
            val at = BlockPos(id, x, y, z)
            if (at in unwritten) return@eachBlock
            if (open != null) {
                extinguish(open, world, at, target, planned(), unwritten, applied)
            } else {
                val block = world.blockAt(at)
                if (block.isFire() && !target.isFire()) {
                    val data = BlockDataCache.of(target.data)
                    if (data != null && target.extras == null) block.paint(data) else target.applyTo(block, physics = false)
                }
                if (!target.isFire()) {
                    val above = block.getRelative(BlockFace.UP)
                    val abovePos = at.copy(y = at.y + 1)
                    if (above.isFire() && planned().value[abovePos]?.target?.isFire() != true && abovePos !in unwritten) {
                        val burning = above.toShape()
                        above.paint(airBlockData())
                        applied += StructureStep.SetBlock(abovePos, AIR, burning)
                    }
                }
            }
        }
    }

    // Second falling sweep: first ran before writes; a gravel wall takes long enough that the
    // world outside (physics is off (!) here) can drop more onto it.
    private suspend fun sweepAgain() {
        if (!layout.anyGravity && !layout.anySnow) return
        val owned = ArrayList<List<StructureStep.SetBlock>>()
        for (part in layout.blocks.parts()) {
            if (part is PackedBlocks) {
                if (throttle.spent()) blockHop()
                if (owns(part.at(0))) owned += part
                continue
            }
            val some = ArrayList<StructureStep.SetBlock>()
            for (step in part) {
                if (throttle.spent()) blockHop()
                if (owns(step.at)) some += step
            }
            owned += some
        }
        val mineNow = Joined.of(owned)
        if (layout.anyGravity) removeFalling(mineNow)
        if (layout.anySnow) {
            fixSnowyGround(world, mineNow, { x, z -> chunkKey(x, z).let { it in chunks && ownsKey(it) } }) {
                if (throttle.spent()) blockHop()
            }
        }
    }

    private suspend fun finishPaste() {
        val open = paste ?: return
        while (true) {
            if (!throttle.spent(CLOCK_EVERY) && open.closeSome(throttle.remainingNanos())) break
            open.pause()
            hop()
            open.resume()
        }
    }

    private suspend fun spawn(spawns: List<StructureStep.SpawnEntity>) {
        val looseEnds = mutableListOf<Pair<Entity, EntityShape>>()
        for (step in spawns) {
            entityCheckpoint()
            if (!owns(step.at)) {
                deferred += step
                continue
            }
            // Do not remove() a living hull before respawn
            val inPlace = step.expected != null
            val before = if (inPlace) null else Bukkit.getEntity(step.entity)?.takeIf { it.isValid }
            val hull = step.shape.spawnInto(world, step.entity, step.entity in keepCargoFor, resurrect = !inPlace)
            if (hull != null) {
                if (hull !== before) applied += step
                services.listeners.whereabouts.remember(hull)
                if (!hull.linkedAsRecorded(step.shape)) looseEnds += hull to step.shape
            } else {
                val why =
                    if (inPlace) "entity is no longer here — a change to it is not a resurrection" else "entity could not be restored"
                skipped += SkippedStep(step.at, why)
            }
        }
        // Other region's knot / boat may not exist yet. One delayed retry
        for ([hull, shape] in looseEnds) restorer.reattachLater(hull, shape)
    }
}
