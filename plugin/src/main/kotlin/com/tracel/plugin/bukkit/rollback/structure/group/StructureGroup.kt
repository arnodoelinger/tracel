package com.tracel.plugin.bukkit.rollback.structure.group

import com.tracel.plugin.util.runtime.messageOrName
import kotlinx.coroutines.CancellationException
import com.tracel.annotations.Unstable
import com.tracel.engine.rollback.structure.StructureStep
import com.tracel.model.world.BlockPos
import com.tracel.model.world.entity.EntityShape
import com.tracel.model.world.entity.leashHolder
import com.tracel.model.world.entity.vehicle
import com.tracel.plugin.bukkit.block.AIR
import com.tracel.plugin.bukkit.block.BlockDataCache
import com.tracel.plugin.bukkit.block.applyTo
import com.tracel.plugin.bukkit.block.toShape
import com.tracel.plugin.bukkit.entity.remember
import com.tracel.plugin.bukkit.entity.spawnInto
import com.tracel.plugin.bukkit.entity.toBlockPos
import com.tracel.plugin.bukkit.entity.toShape
import com.tracel.plugin.bukkit.rollback.structure.block.*
import com.tracel.plugin.bukkit.rollback.structure.block.check.*
import com.tracel.plugin.bukkit.rollback.structure.block.write.apply
import com.tracel.plugin.bukkit.rollback.structure.block.write.place
import com.tracel.plugin.bukkit.rollback.structure.entity.despawn
import com.tracel.plugin.bukkit.rollback.structure.fluid.fixSnowyGround
import com.tracel.plugin.rollback.result.report.SkippedStep
import com.tracel.plugin.rollback.result.report.StructureReport
import com.tracel.plugin.rollback.structure.StructureRestorer
import com.tracel.plugin.rollback.structure.block.write.Applied
import com.tracel.plugin.rollback.structure.block.write.Refused
import com.tracel.plugin.rollback.structure.block.write.Unchanged
import com.tracel.plugin.rollback.structure.dispatchAt
import com.tracel.plugin.rollback.structure.entity.Despawn
import com.tracel.plugin.services.monitoring.CLOCK_EVERY
import com.tracel.plugin.services.monitoring.ENTITY_WEIGHT
import com.tracel.plugin.services.monitoring.NBT_WEIGHT
import com.tracel.plugin.services.monitoring.Throttle
import com.tracel.plugin.util.geometry.chunkKey
import com.tracel.plugin.util.geometry.chunkKeyX
import com.tracel.plugin.util.geometry.chunkKeyZ
import org.bukkit.Bukkit
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.entity.Entity
import java.util.*

/**
 * Apply group structure, a slice of a tick at a time.
 */
@Unstable
internal suspend fun StructureRestorer.applyGroup(
    world: World,
    steps: List<StructureStep>,
    force: Boolean,
    keepCargoFor: Set<UUID>,
    ledgerCargoFor: Set<UUID>,
    ledgerHeldBy: Set<UUID>,
    dumpHeldCargo: Boolean,
    driftOnly: Boolean = false,
    deferred: MutableCollection<StructureStep> = ArrayList(),
): StructureReport {
    val first = steps.firstOrNull() ?: return StructureReport.EMPTY
    (val x, val z) = dispatchAt(first)
    val throttle = Throttle(services.governor, services.listeners.selfManagedWorld, world, x shr 4, z shr 4)
    throttle.admit()
    throttle.enter()
    try {
        return applySliced(
            throttle, world, steps, force, keepCargoFor, ledgerCargoFor, ledgerHeldBy, dumpHeldCargo, driftOnly,
            deferred,
        )
    } finally {
        throttle.leave()
    }
}

private suspend fun StructureRestorer.applySliced(
    throttle: Throttle,
    world: World,
    steps: List<StructureStep>,
    force: Boolean,
    keepCargoFor: Set<UUID>,
    ledgerCargoFor: Set<UUID>,
    ledgerHeldBy: Set<UUID>,
    dumpHeldCargo: Boolean,
    driftOnly: Boolean,
    deferred: MutableCollection<StructureStep>,
): StructureReport {
    val skipped = mutableListOf<SkippedStep>()
    var overwritten = 0
    var blockEntities = 0
    val chunks = HashSet<Long>()
    val owned = HashMap<Long, Boolean>()
    var lastKey = Long.MIN_VALUE
    var lastOwned = false
    var paste: PalettePaste? = null
    var flushed = 0
    val applied = mutableListOf<StructureStep>()

    fun ownsKey(key: Long): Boolean {
        if (key == lastKey) return lastOwned
        val answer = owned.getOrPut(key) {
            runCatching { Bukkit.isOwnedByCurrentRegion(world, chunkKeyX(key), chunkKeyZ(key)) }.getOrDefault(false)
        }
        lastKey = key
        lastOwned = answer
        return answer
    }

    fun owns(at: BlockPos): Boolean = ownsKey(chunkKey(at.x, at.z))

    suspend fun hop() {
        services.listeners.selfManagedWorld.wrote(applied.subList(flushed, applied.size).map { it.at })
        flushed = applied.size
        throttle.nextTick()
        owned.clear()
        lastKey = Long.MIN_VALUE
    }

    suspend fun entityCheckpoint() {
        if (throttle.spent(ENTITY_WEIGHT)) hop()
    }

    suspend fun blockHop() {
        paste?.pause()
        hop()
        paste?.resume()
    }

    // A block with NBT costs more than a plain one
    fun weight(step: StructureStep.SetBlock): Int = if (step.target.extras != null || step.expected.extras != null) NBT_WEIGHT else 1

    // Folia already owns this region.
    // Steps come chunk by chunk, so a key is only boxed when the chunk changes.
    var lastChunk = Long.MIN_VALUE
    for (step in steps) {
        if (throttle.spent()) hop()
        (val x, val z) = dispatchAt(step)
        val key = chunkKey(x, z)
        if (key != lastChunk) {
            chunks += key
            lastChunk = key
        }
    }
    loadChunks(world, chunks, throttle) { hop() }

    val blocks = ArrayList<StructureStep.SetBlock>(steps.size)
    val standalone = ArrayList<StructureStep.SetBlock>(steps.size)
    val gravity = ArrayList<StructureStep.SetBlock>()
    val attached = ArrayList<StructureStep.SetBlock>()
    val removals = ArrayList<StructureStep.RemoveEntity>()
    val unordered = ArrayList<StructureStep.SpawnEntity>()
    var anyGravity = false
    var anySolid = false
    var anySnow = false
    for (step in steps) {
        if (throttle.spent()) hop()
        when (step) {
            is StructureStep.SetBlock -> {
                blocks += step
                val target = ShapeTraits.of(step.target)
                val either = target or ShapeTraits.of(step.expected)
                if (either and ShapeTraits.GRAVITY != 0) anyGravity = true
                if (target and ShapeTraits.SOLID != 0) anySolid = true
                if (either and ShapeTraits.SNOW != 0) anySnow = true
                when {
                    target and ShapeTraits.STANDS_ALONE != 0 -> standalone += step
                    target and ShapeTraits.GRAVITY != 0 -> gravity += step
                    else -> attached += step
                }
            }

            is StructureStep.RemoveEntity -> removals += step
            is StructureStep.SpawnEntity -> unordered += step
        }
    }

    // Spawn leash / vehicle anchors before hangers
    val anchors = HashSet<UUID>()
    for (step in unordered) {
        entityCheckpoint()
        step.shape.extras.leashHolder?.let(anchors::add)
        step.shape.extras.vehicle?.let(anchors::add)
    }
    val spawns = if (anchors.isEmpty()) unordered else unordered.sortedBy { if (it.entity in anchors) 0 else 1 }

    // Despawn first
    val gone = HashSet<UUID>(removals.size)
    for (step in removals) {
        entityCheckpoint()
        if (!owns(dispatchAt(step))) {
            deferred += step
            continue
        }
        when (val outcome = despawn(world, step, ledgerCargoFor, ledgerHeldBy)) {
            is Despawn.Removed -> {
                gone += outcome.uuid
                applied += step
            }
            // Already gone; not an undo target
            Despawn.Absent -> Unit
            is Despawn.Refused -> skipped += SkippedStep(step.at, outcome.reason)
        }
    }
    if (anyGravity) {
        for (falling in overlappingFalling(world, blocks) { entityCheckpoint() }) {
            if (!gone.add(falling.uniqueId)) continue
            falling.dropItem = false

            // Paper still drops unless cancel is set too
            runCatching { falling.cancelDrop = true }
            applied += StructureStep.RemoveEntity(falling.toBlockPos(), falling.uniqueId, falling.toShape())
            falling.remove()
        }
    }

    val hangings: Set<BlockPos> = if (!anySolid) emptySet() else hangingCells(world, chunks, gone) { entityCheckpoint() }
    if (hangings.isNotEmpty()) {
        for (list in arrayOf(standalone, gravity, attached)) {
            val kept = ArrayList<StructureStep.SetBlock>(list.size)
            for (step in list) {
                if (throttle.spent()) hop()
                val blocked = ShapeTraits.of(step.target) and ShapeTraits.SOLID != 0 && step.at in hangings
                if (blocked) skipped += SkippedStep(step.at, "a painting or item frame hangs in this cell") else kept += step
            }
            list.clear()
            list.addAll(kept)
        }
    }

    paste = PalettePaste.tryOpen(world)
    paste?.bind()
    try {
        fun write(step: StructureStep.SetBlock) {
            if (!owns(step.at)) {
                deferred += step
                return
            }
            val outcome = try {
                paste?.place(step, force, driftOnly) ?: run {
                    val block = world.blockAt(step.at)
                    val forced = force && (!driftOnly || block.drifted(step.expected))
                    apply(block, step, forced, dumpHeldCargo)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                skipped += SkippedStep(step.at, "failed: ${failure.messageOrName()}")
                return
            }
            when (outcome) {
                is Applied -> {
                    applied += outcome.step
                    if (outcome.differed) overwritten++
                    if (outcome.step.expected.extras != null) blockEntities++
                }

                is Refused -> {
                    skipped += SkippedStep(step.at, outcome.reason)
                }

                Unchanged -> Unit
            }
        }

        val hanging = ArrayList<StructureStep.SetBlock>(attached.size)
        val held = ArrayList<StructureStep.SetBlock>()
        for (step in attached) {
            if (throttle.spent()) blockHop()
            if (step.target.unsupportedAt(world, step.at)) held += step else hanging += step
        }
        for (list in arrayOf(standalone, hanging, gravity)) {
            for (step in list) {
                write(step)
                if (throttle.spent(weight(step))) blockHop()
            }
        }

        suspend fun sweep(steps: List<StructureStep.SetBlock>): List<StructureStep.SetBlock> {
            val left = ArrayList<StructureStep.SetBlock>()
            for (step in steps) {
                if (!owns(step.at)) {
                    deferred += step
                    continue
                }
                if (step.target.unsupportedAt(world, step.at)) left += step else write(step)
                if (throttle.spent(weight(step))) blockHop()
            }
            return left
        }

        var waiting = sweep(heightOrder(held, descending = false) { if (throttle.spent()) blockHop() })
        if (waiting.isNotEmpty()) {
            waiting = sweep(heightOrder(waiting, descending = true) { if (throttle.spent()) blockHop() })
        }
        while (waiting.isNotEmpty()) {
            val ready = ArrayList<StructureStep.SetBlock>()
            val still = ArrayList<StructureStep.SetBlock>()
            for (step in waiting) {
                if (throttle.spent()) blockHop()
                if (owns(step.at) && !step.target.unsupportedAt(world, step.at)) ready += step else still += step
            }
            if (ready.isEmpty()) break
            for (step in ready) {
                write(step)
                if (throttle.spent(weight(step))) blockHop()
            }
            waiting = still
        }
        for ((at) in waiting) skipped += SkippedStep(at, UNSUPPORTED)
        val unwritten = waiting.mapTo(HashSet()) { it.at }

        var plannedMap: Map<BlockPos, StructureStep.SetBlock>? = null

        // Built when the first fire turns up, and only as fast as the tick allows
        suspend fun planned(): Lazy<Map<BlockPos, StructureStep.SetBlock>> {
            plannedMap?.let { return lazyOf(it) }
            val built = HashMap<BlockPos, StructureStep.SetBlock>(blocks.size * 2)
            for (step in blocks) {
                if (throttle.spent()) blockHop()
                built[step.at] = step
            }
            plannedMap = built
            return lazyOf(built)
        }
        for (list in arrayOf(standalone, attached, gravity)) for ((at, target) in list) {
            if (throttle.spent()) blockHop()
            if (target.isAir() || (unwritten.isNotEmpty() && at in unwritten) || !owns(at)) continue
            val open = paste
            if (open != null) {
                if (open.fireFreeAround(at.x, at.y, at.z)) continue
                extinguish(open, world, at, target, planned(), unwritten, applied)
            } else {
                val block = world.blockAt(at)
                if (block.isFire() && !target.isFire()) {
                    val data = BlockDataCache.of(target.data)
                    if (data != null && target.extras == null) block.paint(data) else target.applyTo(
                        block,
                        physics = false
                    )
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
        unpairOrphanedChests(world, applied) { if (throttle.spent()) blockHop() }

        // Second falling sweep: first ran before writes; a gravel wall takes long enough that the
        // world outside (physics is off (!) here) can drop more onto it.
        val mineNow = ArrayList<StructureStep.SetBlock>()
        if (anyGravity || anySnow) {
            for (step in blocks) {
                if (throttle.spent()) blockHop()
                if (owns(step.at)) mineNow += step
            }
        }
        if (anyGravity && mineNow.any { it.target.hasGravity() || it.expected.hasGravity() }) {
            for (falling in overlappingFalling(world, mineNow) { entityCheckpoint() }) {
                if (!gone.add(falling.uniqueId)) continue
                falling.dropItem = false
                runCatching { falling.cancelDrop = true }
                applied += StructureStep.RemoveEntity(falling.toBlockPos(), falling.uniqueId, falling.toShape())
                falling.remove()
            }
        }

        if (anySnow) fixSnowyGround(world, mineNow, { x, z -> chunkKey(x, z).let { it in chunks && ownsKey(it) } }) {
            if (throttle.spent()) {
                paste?.pause()
                hop()
                paste?.resume()
            }
        }

        paste?.let { open ->
            while (true) {
                if (!throttle.spent(CLOCK_EVERY) && open.closeSome(throttle.remainingNanos())) break
                open.pause()
                hop()
                open.resume()
            }
        }
    } finally {
        paste?.close()
    }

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
    for ([hull, shape] in looseEnds) reattachLater(hull, shape)

    // What the last turn wrote; the earlier ones were marked as they went
    services.listeners.selfManagedWorld.wrote(applied.subList(flushed, applied.size).map { it.at })
    return StructureReport(applied, skipped, overwritten)
}

private suspend fun heightOrder(
    steps: List<StructureStep.SetBlock>,
    descending: Boolean,
    pace: suspend () -> Unit,
): List<StructureStep.SetBlock> {
    val byHeight = HashMap<Int, MutableList<StructureStep.SetBlock>>()
    for (step in steps) {
        pace()
        byHeight.getOrPut(step.at.y) { ArrayList() } += step
    }
    val heights = if (descending) byHeight.keys.sortedDescending() else byHeight.keys.sorted()
    val out = ArrayList<StructureStep.SetBlock>(steps.size)
    for (y in heights) {
        pace()
        out += byHeight.getValue(y)
    }
    return out
}
