package com.tracel.platform.paper.unseen

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.api.world.LookupArea
import com.tracel.engine.capture.world.WorldRecorder
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.eachCell
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockEdits
import com.tracel.platform.common.capture.AirBlock
import com.tracel.platform.common.capture.Ignored
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.capture.blame.causeOr
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.shadow.chunk.AreaChunks
import com.tracel.platform.common.shadow.chunk.SectionHandles
import com.tracel.platform.common.shadow.chunk.SectionShadow
import com.tracel.platform.common.tick.TickBudgets
import com.tracel.platform.common.tick.TickGovernor
import com.tracel.platform.paper.capture.at
import com.tracel.platform.paper.server.block.leavesWithOthers
import com.tracel.platform.paper.server.handle
import com.tracel.platform.paper.server.serverIsStopping
import kotlinx.coroutines.*
import org.bukkit.Bukkit
import org.bukkit.Chunk
import org.bukkit.World
import org.bukkit.entity.Player
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.logging.Logger
import kotlin.time.Duration.Companion.milliseconds

/**
 * Block changes the server never told anyone about.
 */
internal class UnseenChanges(
    private val scope: CoroutineScope,
    private val unit: UnitOfWork,
    private val governor: TickGovernor,
    private val logging: LoggingSettings,
    selfManagedWorld: SelfManagedWorldGuard,
    private val ignored: Ignored,
    private val worldCapture: WorldRecorder,
    private val pending: PendingCaptures,
    private val handles: SectionHandles,
) {
    private val shadows = ConcurrentHashMap<UUID, ConcurrentHashMap<Long, ChunkShadow>>()
    private val bytes = AtomicLong()
    // Nanos compare by difference, so it starts at now: any other start overflows into "just now"
    private val quietAt = AtomicLong(System.nanoTime())

    init {
        // A rollback writes without events; what it put back is not someone else's doing
        selfManagedWorld.onWrote = { steps -> explain(steps) }
        selfManagedWorld.onWroteCells = ::explain
        // Snow under a flower, the top of a door, a chest's other half: a rollback turn takes whatever it moved
        selfManagedWorld.onRestore = ::quiet
        // A developer stop leaves the world running: start compares it with what the shadows saw before
        parked.getAndSet(null)?.let { old ->
            shadows.putAll(old.shadows)
            bytes.set(old.bytes.get())
            quietAt.set(old.quietAt.get())
        }
        scope.coroutineContext[Job]?.invokeOnCompletion { parked.set(this) }
    }

    /**
     * Something `Tracel` accounts for touched [cell].
     *
     * Any thread.
     */
    fun explain(cell: BlockPos) {
        val shadow = shadows[cell.world.uuid]?.get(key(cell.x shr 4, cell.z shr 4)) ?: return
        shadow.explain(cell.x and 15, cell.y, cell.z and 15)
    }

    /**
     * [explain], for each of [steps].
     */
    fun explain(steps: List<StructureStep>) {
        val cells = LongArray(SectionShadow.CELLS / Long.SIZE_BITS)
        var shadow: ChunkShadow? = null
        var sectionY = 0
        steps.eachCell(
            open = { world, x, y, z ->
                shadow?.explain(sectionY, cells)
                cells.fill(0L)
                shadow = shadows[world.uuid]?.get(key(x, z))
                sectionY = y
            },
        ) { cell -> cells[cell shr 6] = cells[cell shr 6] or (1L shl cell) }
        shadow?.explain(sectionY, cells)
    }

    /**
     * [explain], for [cells] of the section at [x], [y], [z], a bit each.
     */
    fun explain(world: WorldId, x: Int, y: Int, z: Int, cells: LongArray) {
        shadows[world.uuid]?.get(key(x, z))?.explain(y, cells)
    }

    /**
     * A plugin just changed the world quietly, somewhere:
     * whatever any shadow sees next is not to be logged.
     */
    fun quiet() {
        quietAt.set(System.nanoTime())
    }

    /**
     * Starts shadowing [chunk].
     */
    @RunsOn(ThreadContext.REGION)
    fun watch(chunk: Chunk) {
        if (!watches(chunk.world)) return
        val byChunk = shadows.computeIfAbsent(chunk.world.uid) { ConcurrentHashMap() }
        val key = key(chunk.x, chunk.z)
        byChunk[key]?.let { old ->
            if (old.retiredAt == 0L) return
            record(old, old.settle())
        }
        if (bytes.get() > MAX_BYTES) return
        val live = handles.chunk(chunk.world.handle, chunk.x, chunk.z) ?: return
        val sections = handles.sections(live)
        val shadow = ChunkShadow(
            chunk.world.uid, chunk.x, chunk.z, handles.minSectionY(live),
            Array(sections.size) { i -> sections[i]?.let { SectionShadow.of(handles, it) } },
        )
        byChunk[key] = shadow
        bytes.addAndGet(shadow.bytes)
    }

    /**
     * One more look at [chunk] before it goes; what it still suspects settles a moment later.
     */
    @RunsOn(ThreadContext.REGION)
    fun unload(chunk: Chunk) {
        val shadow = shadows[chunk.world.uid]?.get(key(chunk.x, chunk.z)) ?: return
        look(chunk.world, shadow)
        bytes.addAndGet(-shadow.bytes)
        shadow.retire()
    }

    /**
     * The world is gone, and its shadows with it.
     */
    fun unload(world: World) {
        shadows.remove(world.uid)?.values?.forEach { bytes.addAndGet(-it.bytes) }
    }

    /**
     * Looks at the chunks around [player] it has not looked at in a second.
     */
    @RunsOn(ThreadContext.REGION)
    fun around(player: Player) {
        val world = player.world
        if (!watches(world)) return
        val byChunk = shadows.computeIfAbsent(world.uid) { ConcurrentHashMap() }
        val center = player.location
        val cx = center.blockX shr 4
        val cz = center.blockZ shr 4
        val due = System.nanoTime() - NEAR_NANOS
        for (dx in -NEAR_CHUNKS..NEAR_CHUNKS) for (dz in -NEAR_CHUNKS..NEAR_CHUNKS) {
            val x = cx + dx
            val z = cz + dz
            if (!Bukkit.isOwnedByCurrentRegion(world, x, z)) continue
            val shadow = byChunk[key(x, z)]

            // Loaded before Tracel was, so no load event ever named it: shadowed from the first look on
            if (shadow == null) {
                if (world.isChunkLoaded(x, z) && !metered { watch(world.getChunkAt(x, z)) }) return
                continue
            }
            if (shadow.retiredAt == 0L && shadow.lookedAt - due < 0 && !metered { look(world, shadow) }) return
        }
    }

    /**
     * [lookNow] on the thread of a click, for the chunks of [area] it owns; the shadows that turned something up.
     */
    fun lookHere(area: LookupArea): List<ChunkShadow> {
        val world = area.world?.let(Bukkit::getWorld) ?: return emptyList()
        val byChunk = shadows[world.uid] ?: return emptyList()
        val found = ArrayList<ChunkShadow>()
        for (key in AreaChunks.of(area, NOW_CHUNKS)) {
            val shadow = byChunk[key]?.takeIf { it.retiredAt == 0L } ?: continue
            if (!Bukkit.isOwnedByCurrentRegion(world, shadow.x, shadow.z)) continue
            if (!metered { look(world, shadow) }) break
            if (shadow.suspects()) found += shadow
        }
        return found
    }

    /**
     * What [lookHere] turned up, given a moment for a late logger to claim it, then written.
     */
    suspend fun settleSoon(found: List<ChunkShadow>) {
        if (found.isEmpty()) return
        delay(LATE_LOGGER_MILLIS.milliseconds)
        for (shadow in found) record(shadow, shadow.settle())
    }

    /**
     * Someone is about to read the history of [area].
     */
    suspend fun lookNow(area: LookupArea) {
        val world = area.world?.let(Bukkit::getWorld) ?: return
        val byChunk = shadows[world.uid] ?: return
        val looked = AreaChunks.of(area, NOW_CHUNKS).mapNotNull { byChunk[it] }.filter { it.retiredAt == 0L }
        if (looked.isEmpty()) return
        val found = coroutineScope {
            looked.map { shadow ->
                async {
                    val done = CompletableDeferred<Boolean>()
                    governor.whenRoom(WorldId(world.uid), shadow.x, shadow.z) {
                        done.complete(runCatching { look(world, shadow); shadow.suspects() }.getOrDefault(false))
                        true
                    }
                    done.await()
                }
            }.awaitAll()
        }
        if (found.none { it }) return
        delay(LATE_LOGGER_MILLIS.milliseconds)
        for (shadow in looked) record(shadow, shadow.settle())
    }

    /**
     * Looks at chunks nobody stands near, and settles the suspects of the ones unloaded.
     */
    fun start() {
        scope.launch {
            while (isActive) {
                delay(SWEEP_MILLIS.milliseconds)
                if (serverIsStopping()) return@launch
                val now = System.nanoTime()
                for ([uid, byChunk] in shadows) {
                    val world = Bukkit.getWorld(uid) ?: continue
                    for ([key, shadow] in byChunk) {
                        if (shadow.retiredAt != 0L) {
                            if (now - shadow.retiredAt < GRACE_NANOS) continue
                            byChunk.remove(key, shadow)
                            record(shadow, shadow.settle())
                            continue
                        }
                        if (now - shadow.lookedAt < FAR_NANOS) continue
                        governor.whenRoom(WorldId(world.uid), shadow.x, shadow.z) {
                            if (shadow.retiredAt == 0L) look(world, shadow)
                            true
                        }
                    }
                }
            }
        }
    }

    private fun watches(world: World): Boolean = logging.at(world).let { (val blocks, val unseen) -> blocks && unseen }

    private inline fun metered(look: () -> Unit): Boolean {
        val budget = TickBudgets.here()
        if (budget == null) {
            look()
            return true
        }
        return budget.tryRun { look(); true } ?: false
    }

    private fun look(world: World, shadow: ChunkShadow) {
        // Parked: a look now would take what it found to a closed store
        if (!scope.isActive) return
        val live = handles.chunk(world.handle, shadow.x, shadow.z) ?: return
        if (quietAt.get() - shadow.lookedAt > 0) {
            val before = shadow.bytes
            shadow.absorb(handles, live)
            bytes.addAndGet(shadow.bytes - before)
            return
        }
        val before = shadow.bytes
        val confirmed = shadow.look(handles, live, ::ignored)
        bytes.addAndGet(shadow.bytes - before)
        record(shadow, confirmed)
    }

    private fun record(shadow: ChunkShadow, found: List<ChunkShadow.Suspect>) {
        if (found.isEmpty()) return
        val world = WorldId(shadow.world)
        val alike = HashMap<Triple<ActionKind, Long, UUID?>, MutableList<BlockEdit>>()
        for (s in found) {
            val action = when {
                isAir(s.was) -> ActionKind.BLOCK_PLACE
                isAir(s.now) -> ActionKind.BLOCK_BREAK
                else -> ActionKind.BLOCK_CHANGE
            }
            val edit = s.edit(world, shadow.x, shadow.z)
            if (ignored.edit(edit)) continue
            val by = if (isAir(s.now) && edit.before.leavesWithOthers(edit.at)) TouchCell.lately(edit.at) else null
            alike.getOrPut(Triple(action, s.millis, by)) { ArrayList() } += edit
        }
        pending.launch {
            for ([what, edits] in alike) {
                val [action, millis, by] = what
                val batch = BlockEdits(
                    action,
                    causeOr(by, CauseKind.UNSEEN),
                    by?.let(HolderId::Player),
                    millis,
                    edits,
                )
                unit.atomically { worldCapture.record(batch) }
            }
        }
    }

    // Fire and fluids come and go by the thousand with events Tracel already follows;
    // a stray one is never worth a line.
    private fun ignored(was: String, now: String): Boolean = kindOf(was) in RESTLESS && kindOf(now) in RESTLESS

    private fun kindOf(data: String): String = data.substringBefore('[')

    private fun isAir(data: String): Boolean = AirBlock.entries.any { it.id == kindOf(data) }

    private fun key(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)

    companion {
        private val RESTLESS = setOf(
            "minecraft:air", "minecraft:cave_air", "minecraft:void_air",
            "minecraft:fire", "minecraft:soul_fire",
            "minecraft:water", "minecraft:lava", "minecraft:bubble_column",
        )

        private const val NEAR_CHUNKS = 6
        private const val NOW_CHUNKS = 64
        private const val LATE_LOGGER_MILLIS = 100L
        private const val NEAR_NANOS = 1_000_000_000L
        private const val FAR_NANOS = 30_000_000_000L
        private const val SWEEP_MILLIS = 5_000L
        private const val GRACE_NANOS = 5_000_000_000L
        private const val MAX_BYTES = 64L shl 20

        private val parked = AtomicReference<UnseenChanges?>()

        fun of(logger: Logger, build: (SectionHandles) -> UnseenChanges): UnseenChanges? {
            val handles = runCatching { SectionHandles() }.getOrElse { failure ->
                logger.warning(
                    "Unseen changes are off: this server keeps its chunks where Tracel does not look (${failure.messageOrName()}).",
                )
                return null
            }
            return build(handles)
        }
    }
}
