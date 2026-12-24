package com.tracel.platform.paper.bukkit.shadow

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.annotations.Unstable
import com.tracel.api.world.LookupArea
import com.tracel.engine.capture.world.WorldRecorder
import com.tracel.engine.common.io.Then
import com.tracel.engine.common.io.failed
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.rescueAll
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.log.WorldLog
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.world.*
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockEdits
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.store.admin.StoreAdmin
import com.tracel.platform.paper.capture.Ignored
import com.tracel.platform.paper.cartridges.common.AirBlock
import com.tracel.platform.paper.config.LoggingSettings
import com.tracel.platform.paper.services.monitoring.Telemetry
import com.tracel.platform.paper.services.monitoring.TickBudgets
import com.tracel.platform.paper.services.monitoring.TickGovernor
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.bukkit.Bukkit
import org.bukkit.Chunk
import org.bukkit.World
import org.bukkit.plugin.Plugin
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

/**
 * Changes made before `Tracel` was here, found on their own.
 */
@Unstable
internal class GenesisAudit(
    private val plugin: Plugin,
    private val scope: CoroutineScope,
    private val unit: UnitOfWork,
    private val governor: TickGovernor,
    private val logging: LoggingSettings,
    private val store: StoreAdmin,
    private val worldLog: WorldLog,
    private val ignored: Ignored,
    private val worldCapture: WorldRecorder,
    private val handles: SectionHandles,
    private val genesis: Genesis,
    private val audited: AuditedChunks,
) {
    private val born = ConcurrentHashMap<UUID, MutableSet<Long>>()
    private val running = ConcurrentHashMap<Pair<UUID, Long>, Deferred<Unit>>()
    private val lanes = Semaphore(LANES)

    /**
     * [chunk] loaded; one the server just [made] has nothing to find, and is never looked at.
     */
    @RunsOn(ThreadContext.REGION)
    fun loaded(chunk: Chunk, made: Boolean) {
        if (made) born.computeIfAbsent(chunk.world.uid) { ConcurrentHashMap.newKeySet() } += genesis.key(chunk.x, chunk.z)
    }

    /**
     * Starts looking at whatever of [chunks] of [world] has not been looked at, a tile at a time on every lane there is,
     * and says when all of it is done; `null` when there was nothing to do.
     *
     * Asking twice for the same tile waits on the one look.
     */
    @Suppress("DeferredResultUnused")
    fun request(world: World, chunks: Collection<Long>): Deferred<Unit>? {
        if (logging.at(world).let { !it.blocks || !it.predates }) return null
        val uid = world.uid
        val tiles = chunks.filter { uid to it !in audited }.map(::tileOf).toSet()
        if (tiles.isEmpty()) return null
        val looks = tiles.map { tile ->
            running.computeIfAbsent(uid to tile) {
                scope.async(start = CoroutineStart.LAZY) {
                    try {
                        rescueAll({ failure ->
                            Telemetry.error(failure)
                            plugin.logger.failed("Could not look for changes made before Tracel.", failure, Then.SKIPPED)
                        }) {
                            lanes.withPermit { look(world, tile) }
                        }
                    } finally {
                        running.remove(uid to tile)
                    }
                }
            }.also(Deferred<Unit>::start)
        }
        return scope.async { looks.awaitAll() }
    }

    /**
     * [request] for the chunks [area] covers, nearest its middle first and no more than [MAX_CHUNKS] of them; a whole
     * world is too much to ask and gets nothing.
     */
    fun request(area: LookupArea): Deferred<Unit>? {
        val world = area.world?.let(Bukkit::getWorld) ?: return null
        return request(world, AreaChunks.of(area, MAX_CHUNKS))
    }

    /**
     * Writes down, now and then, the chunks the server made while Tracel was here.
     */
    fun start() {
        scope.launch {
            while (isActive) {
                delay(BORN_EVERY.milliseconds)
                for ([world, keys] in born) {
                    val fresh = keys.toList()
                    if (fresh.isEmpty()) continue
                    keys.removeAll(fresh.toSet())
                    withContext(Dispatchers.IO) { audited.mark(world, fresh) }
                }
            }
        }
    }

    private suspend fun look(world: World, tile: Long) {
        val uid = world.uid
        val keys = (0 until TILE * TILE).map { genesis.key(xOf(tile) + it % TILE, zOf(tile) + it / TILE) }
            .filter { uid to it !in audited && born[uid]?.contains(it) != true }
        if (keys.isEmpty()) return
        val made = withContext(Dispatchers.Default) {
            genesis.area(world, keys.minOf(::xOf), keys.minOf(::zOf), keys.maxOf(::xOf), keys.maxOf(::zOf))
        }
        val millis = (store.report().oldestMillis ?: (System.currentTimeMillis() - DAY_MILLIS)) - 1
        val done = keys.filter { audit(world, xOf(it), zOf(it), made.getValue(it), millis) }
        withContext(Dispatchers.IO) { audited.mark(uid, done) }
    }

    private fun tileOf(key: Long): Long =
        genesis.key(Math.floorDiv(xOf(key), TILE) * TILE, Math.floorDiv(zOf(key), TILE) * TILE)

    /**
     * Logs what [x], [z] has that generation did not leave there; `false` if it could not be read this time.
     */
    private suspend fun audit(world: World, x: Int, z: Int, made: Any, millis: Long): Boolean {
        val worldId = WorldId(world.uid)
        val known = HashSet<BlockPos>()
        val region = LookupRegion(worldId, x, x, z, z)
        for ((val at, val subject) in worldLog.query(LookupFilter(region = region, limit = Int.MAX_VALUE))) {
            if (subject is ChangeSubject.Block) known += at
        }

        // Someone asked about it, so it is loaded if it has to be; never made means never touched
        val edits = CompletableDeferred<List<BlockEdit>?>()
        world.getChunkAtAsync(x, z, false).whenComplete { chunk, failure ->
            when {
                failure != null -> edits.complete(null)
                chunk == null -> edits.complete(emptyList())
                else -> {
                    val pass = Comparison(made)
                    governor.whenRoom(world, x, z) {
                        val finished = runCatching { compare(world, worldId, x, z, pass, known) }.getOrElse {
                            edits.complete(null)
                            return@whenRoom true
                        }
                        if (finished) edits.complete(pass.out.takeIf { !pass.lost })
                        finished
                    }
                }
            }
        }
        val found = edits.await() ?: return false
        for ([action, cells] in found.filterNot(ignored::edit).groupBy(::actionOf)) {
            val batch = BlockEdits(action, CauseKind.PREDATES, null, millis, cells)
            unit.atomically { worldCapture.record(batch) }
        }
        return true
    }

    private class Comparison(val made: Any) {
        var next = 0
        var lost = false
        val out = ArrayList<BlockEdit>()
    }

    @RunsOn(ThreadContext.REGION)
    private fun compare(world: World, worldId: WorldId, x: Int, z: Int, pass: Comparison, known: Set<BlockPos>): Boolean {
        val live = handles.chunk(world, x, z)
        if (live == null) {
            pass.lost = pass.next > 0
            return true
        }
        val minSection = handles.minSectionY(live)
        val born = handles.sections(pass.made)
        val now = handles.sections(live)
        val budget = TickBudgets.here()
        while (pass.next < born.size) {
            if (pass.next > 0 && budget != null && budget.exhausted()) return false
            val i = pass.next++
            val a = born[i] ?: continue
            val b = now.getOrNull(i) ?: continue
            SectionShadow.of(handles, a).diff(handles, b) { index, was, isNow ->
                if (handles.block(was) === handles.block(isNow)) return@diff
                val before = handles.name(was)
                val after = handles.name(isNow)
                if (NaturalDrift.drifted(before, after)) return@diff
                val at = BlockPos(
                    worldId,
                    (x shl 4) or (index and 15),
                    ((minSection + i) shl 4) or (index ushr 8),
                    (z shl 4) or ((index ushr 4) and 15),
                )
                if (at !in known) pass.out += BlockEdit(at, BlockShape(BlockDataKey(before)), BlockShape(BlockDataKey(after)))
            }
        }
        return true
    }

    private fun actionOf(edit: BlockEdit): ActionKind = when {
        isAir(edit.before.data.value) -> ActionKind.BLOCK_PLACE
        isAir(edit.after.data.value) -> ActionKind.BLOCK_BREAK
        else -> ActionKind.BLOCK_CHANGE
    }

    private fun isAir(data: String): Boolean = AirBlock.entries.any { it.id == data.substringBefore('[') }

    private fun xOf(key: Long): Int = (key shr 32).toInt()

    private fun zOf(key: Long): Int = key.toInt()

    companion {
        // Chunks made together: the surrounding ring is paid for once per tile
        private const val TILE = 4
        private const val BORN_EVERY = 5_000L
        private const val MAX_CHUNKS = 1024
        private val LANES = Runtime.getRuntime().availableProcessors().let { (it / 2).coerceIn(1, 4) }
        private const val DAY_MILLIS = 86_400_000L

        fun of(plugin: Plugin, build: (SectionHandles, Genesis, AuditedChunks) -> GenesisAudit): GenesisAudit? {
            val handles = SectionHandles.load().getOrNull() ?: return null
            val genesis = Genesis.load().getOrElse { failure ->
                plugin.logger.warning(
                    "Changes made before Tracel are not looked for: this server makes chunks where Tracel does not look (${failure.messageOrName()}).",
                )
                return null
            }
            val audited = AuditedChunks(plugin.dataFolder.toPath().resolve("genesis"))
            return build(handles, genesis, audited)
        }
    }
}
