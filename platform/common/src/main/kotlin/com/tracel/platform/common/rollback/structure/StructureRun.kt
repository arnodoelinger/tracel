package com.tracel.platform.common.rollback.structure

import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.reason
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.BlockOutcome.Applied
import com.tracel.engine.model.rollback.BlockOutcome.AsPlanned
import com.tracel.engine.model.rollback.BlockOutcome.Refused
import com.tracel.engine.model.rollback.BlockOutcome.Unchanged
import com.tracel.engine.model.rollback.Despawn
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.SkippedStep
import com.tracel.engine.model.rollback.StructurePass
import com.tracel.engine.model.rollback.StructureReport
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.loose
import com.tracel.engine.model.rollback.packed
import com.tracel.engine.model.rollback.parts
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.chunkKey
import com.tracel.engine.model.world.chunkKeyX
import com.tracel.engine.model.world.chunkKeyZ
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.rollback.job.RollbackTracker
import com.tracel.engine.rollback.structure.NOTHING_TO_HANG_ON
import com.tracel.engine.rollback.structure.group.BlockPlacer
import com.tracel.engine.rollback.structure.group.WrittenSteps
import com.tracel.engine.rollback.structure.group.spawnOrder
import com.tracel.engine.rollback.world.SharedSink
import com.tracel.platform.common.capture.AIR
import com.tracel.platform.common.rollback.block.blockAt
import com.tracel.platform.common.rollback.block.isFire
import com.tracel.platform.common.rollback.block.unsupportedAt
import com.tracel.platform.common.rollback.paste.PalettePaste
import com.tracel.platform.common.rollback.paste.chunk.SectionDraft
import com.tracel.platform.common.rollback.world.LiveEntity
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.rollback.world.PARROT
import com.tracel.platform.common.tick.CLOCK_EVERY
import com.tracel.platform.common.tick.ENTITY_WEIGHT
import com.tracel.platform.common.tick.NBT_WEIGHT
import com.tracel.platform.common.tick.Throttle
import kotlinx.coroutines.CancellationException
import java.util.UUID

private const val TELL_EVERY = 65_536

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
    private val world: LiveWorld,
    private val group: WriteGroup,
    private val pass: StructurePass,
    private val deferred: SharedSink<StructureStep>,
    private val tracker: RollbackTracker?,
) {
    private val skipped = mutableListOf<SkippedStep>()
    private val applied = WrittenSteps()
    private val chunks = HashSet<Long>()
    private val owned = HashMap<Long, Boolean>()
    private val gone = HashSet<UUID>()
    private var overwritten = 0
    private var untold = 0
    private var untracked = 0
    private var lastKey = Long.MIN_VALUE
    private var lastOwned = false
    private var paste: PalettePaste? = null
    private var runShapes: List<BlockShape>? = null
    private var runStates = emptyArray<Any?>()
    private var layout = group.layout
    private var draftsOf: PackedBlocks? = null
    private var drafts = emptyList<SectionDraft>()
    private var nextDraft = 0

    suspend fun run(): StructureReport {
        collectChunks()
        loadChunks()
        val spawns = spawnOrder(layout.spawns) { entityCheckpoint() }

        despawnFirst()
        if (layout.anyGravity) removeFalling(layout.blocks)
        skipHangings()

        paste = PalettePaste.tryOpen(world)
        paste?.bind()
        try {
            val waiting = placer().place(layout)
            for ((at) in waiting) skipped += SkippedStep(at, NOTHING_TO_HANG_ON)
            putOutFires()
            unpairChests(world, applied.all()) { if (throttle.spent()) blockHop() }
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
        val answer = owned.getOrPut(key) { world.owns(chunkKeyX(key), chunkKeyZ(key)) }
        lastKey = key
        lastOwned = answer
        return answer
    }

    private fun owns(at: BlockPos): Boolean = ownsKey(chunkKey(at.x, at.z))

    private fun flush() {
        untold = 0
        tracker?.advance(untracked)
        untracked = 0
        restorer.written.wrote(applied.fresh())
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
        untold += weight
        if (untold >= TELL_EVERY) flush()
        if (throttle.spent(weight)) blockHop()
    }

    // A block with NBT costs more than a plain one
    private fun weight(target: BlockShape, expected: BlockShape): Int =
        if (target.extras != null || expected.extras != null) NBT_WEIGHT else 1

    // Folia already owns this region.
    // Steps come chunk by chunk, so a key is only boxed when the chunk changes.
    private suspend fun collectChunks() {
        for (tile in group.steps.packed()) chunks += chunkKey(tile.x(0), tile.z(0))
        var lastChunk = Long.MIN_VALUE
        for (step in group.steps.loose()) {
            if (throttle.spent()) hop()
            (val x, val z) = restorer.placeOf(step)
            val key = chunkKey(x, z)
            if (key != lastChunk) {
                chunks += key
                lastChunk = key
            }
        }
    }

    private suspend fun loadChunks() {
        for (key in chunks) {
            if (world.isLoaded(chunkKeyX(key), chunkKeyZ(key))) continue
            throttle.leave()
            try {
                world.load(chunkKeyX(key), chunkKeyZ(key))
            } finally {
                throttle.enter()
            }
            entityCheckpoint()
        }
    }

    private suspend fun despawnFirst() {
        for (step in layout.removals) {
            entityCheckpoint()
            untracked++
            if (!owns(restorer.placeOf(step))) {
                deferred += step
                continue
            }
            when (val outcome = restorer.despawn(world, step, pass)) {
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
            if (!gone.add(falling.id)) continue
            applied += StructureStep.RemoveEntity(falling.at, falling.id, falling.shape)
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
        unsupported = { (val at, val target) -> !target.isFire && target.unsupportedAt(world, at) },
        write = ::write,
        paste = { tile, index -> pasted(tile, index).also { untracked += it - index } },
        weigh = ::weight,
        pace = ::pace,
        deferred = deferred,
    )

    // The usual blocks, written as planned without a step made for them
    private fun pasted(tile: PackedBlocks, index: Int): Int {
        val open = paste ?: return index
        val x = tile.x(index)
        val z = tile.z(index)
        if (!ownsKey(chunkKey(x, z)) || open.capturing()) return index
        val draft = draftAt(tile, index)
        if (draft != null && open.swap(tile, draft)) {
            applied.add(tile, index, draft.until, told = true)
            restorer.written.wrote(tile.world, tile.tileX, tile.y(index) shr 4, tile.tileZ, draft.cells)
            return draft.until
        }
        if (tile.shapes !== runShapes) {
            runShapes = tile.shapes
            runStates = open.runStates(tile)
        }
        val end = open.placeRun(tile, runStates, index)
        if (end > index) {
            applied.add(tile, index, end)
            return end
        }
        val done = runCatching {
            open.placePlain(
                world = world,
                x = x,
                y = tile.y(index),
                z = z,
                target = tile.target(index),
                expected = tile.expected(index),
            )
        }.getOrNull()
        if (done == PalettePaste.Fast.WRITTEN) applied.add(tile, index)
        return if (done == PalettePaste.Fast.WRITTEN || done == PalettePaste.Fast.UNCHANGED) index + 1 else index
    }

    private fun draftAt(tile: PackedBlocks, index: Int): SectionDraft? {
        if (tile !== draftsOf) {
            draftsOf = tile
            drafts = group.drafts[tile].orEmpty()
            nextDraft = 0
        }
        while (nextDraft < drafts.size && drafts[nextDraft].from < index) nextDraft++
        return drafts.getOrNull(nextDraft)?.takeIf { it.from == index }
    }

    private fun write(planned: StructureStep.SetBlock) {
        untracked++
        if (!owns(planned.at)) {
            deferred += planned
            return
        }
        // A flame caught halfway through a blaze would only go on with it
        val dies = planned.target.isFire && !world.keepsFire && !world.blockAt(planned.at).keepsFire
        val step = if (dies) planned.copy(target = AIR) else planned
        val outcome = try {
            paste?.place(world, step, pass) ?: restorer.apply(world, step, pass)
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

    private suspend fun putOutFires() {
        if (layout.blocks.isEmpty()) return
        putOutBlaze(
            world = world,
            chunks = chunks,
            paste = paste,
            owns = ::ownsKey,
            pace = { if (throttle.spent()) blockHop() },
            out = { applied += it },
        )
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
        val looseEnds = mutableListOf<Pair<LiveEntity, EntityShape>>()
        for (step in spawns) {
            entityCheckpoint()
            untracked++
            if (!owns(step.at)) {
                deferred += step
                continue
            }
            // Do not remove() a living hull before respawn
            val inPlace = step.expected != null
            val before = if (inPlace) null else restorer.server.entity(step.entity)
            // It may have sat down on a shoulder since
            if (!inPlace && before == null && step.shape.type.value == PARROT) {
                val _ = world.unshoulder(step.entity, step.shape.x, step.shape.y, step.shape.z)
            }
            val hull = world.spawn(step.shape, step.entity, keepCargo = step.entity in pass.keepCargoFor, resurrect = !inPlace)
            if (hull != null) {
                if (hull.id != before?.id) applied += step
                restorer.whereabouts.remember(hull.id, HolderId.Block(hull.at))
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
