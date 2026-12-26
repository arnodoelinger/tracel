package com.tracel.platform.common.shadow

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.annotations.Unstable
import com.tracel.api.world.LookupArea
import com.tracel.engine.capture.world.WorldRecorder
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.common.io.Then
import com.tracel.engine.common.io.failed
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.rescueAll
import com.tracel.engine.log.WorldLog
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.world.*
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockEdits
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.rollback.origin.Origin
import com.tracel.platform.common.capture.AirBlock
import com.tracel.platform.common.capture.Ignored
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.rollback.world.LiveServer
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.shadow.chunk.AreaChunks
import com.tracel.platform.common.shadow.chunk.ChunkArea
import com.tracel.platform.common.shadow.chunk.LiveChunks
import com.tracel.platform.common.shadow.chunk.SectionHandles
import com.tracel.platform.common.shadow.genesis.Genesis
import com.tracel.platform.common.shadow.origin.OriginSearch
import com.tracel.platform.common.tick.TickGovernor
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.nio.file.Path
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Logger
import kotlin.time.Duration.Companion.milliseconds

/**
 * Changes made before `Tracel` was here, found on their own.
 */
@Unstable
public class GenesisAudit(
    private val logger: Logger,
    private val server: LiveServer,
    private val scope: CoroutineScope,
    private val unit: UnitOfWork,
    governor: TickGovernor,
    private val logging: (WorldId) -> LoggingSettings,
    private val worldLog: WorldLog,
    private val ignored: Ignored,
    private val worldCapture: WorldRecorder,
    private val handles: SectionHandles,
    private val genesis: Genesis,
    private val audited: AuditedChunks,
) {
    private val live = LiveChunks(governor, handles)
    private val audit = ChunkAudit(handles, genesis, live)
    private val born = ConcurrentHashMap<UUID, MutableSet<Long>>()
    private val running = ConcurrentHashMap<Pair<UUID, Long>, Deferred<Unit>>()
    private val lanes = Semaphore(LANES)

    /**
     * A chunk of [world] loaded; one the server just [made] has nothing to find, and is never looked at.
     */
    @RunsOn(ThreadContext.REGION)
    public fun loaded(world: WorldId, cx: Int, cz: Int, made: Boolean) {
        if (made) born.computeIfAbsent(world.uuid) { ConcurrentHashMap.newKeySet() } += AreaChunks.key(cx, cz)
    }

    /**
     * What a rollback past the first thing logged goes back to.
     */
    public fun origin(): Origin = GenesisOrigin(server, logging, OriginSearch(handles, genesis, live))

    /**
     * Starts looking at whatever of [chunks] of [world] has not been looked at, a tile at a time on
     * every lane there is, and says when all of it is done; `null` when there was nothing to do.
     *
     * Asking twice for the same tile waits on the one look.
     */
    @Suppress("DeferredResultUnused")
    public fun request(world: LiveWorld, chunks: Collection<Long>): Deferred<Unit>? {
        if (logging(world.id).let { !it.blocks || !it.predates }) return null
        val uid = world.id.uuid
        val tiles = chunks.filter { !audited.has(uid, it) }.map(::tileOf).toSet()
        if (tiles.isEmpty()) return null
        val looks = tiles.map { tile ->
            running.computeIfAbsent(uid to tile) {
                scope.async(start = CoroutineStart.LAZY) {
                    try {
                        rescueAll({ failure ->
                            Telemetry.error(failure)
                            logger.failed("Could not look for changes made before Tracel.", failure, Then.SKIPPED)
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
     * [request] for the chunks [area] covers, nearest its middle first and no more than
     * [MAX_CHUNKS] of them; a whole world is too much to ask and gets nothing.
     */
    public fun request(area: LookupArea): Deferred<Unit>? {
        val world = area.world?.let { server.world(WorldId(it)) } ?: return null
        return request(world, AreaChunks.of(area, MAX_CHUNKS))
    }

    /**
     * Writes down, now and then, the chunks the server made while `Tracel` was here.
     */
    public fun start() {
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

    private suspend fun look(world: LiveWorld, tile: Long) {
        val uid = world.id.uuid
        val [x, z] = AreaChunks.xOf(tile) to AreaChunks.zOf(tile)
        val chunks = ChunkArea(x, z, x + TILE - 1, z + TILE - 1).chunks()
            .filter { !audited.has(uid, it) && born[uid]?.contains(it) != true }
        if (chunks.isEmpty()) return
        val millis = (worldLog.beganAt() ?: System.currentTimeMillis()) - 1
        val found = waiting { audit.look(world, chunks) }
        for ([chunk, finds] in found) record(world.id, chunk, finds, millis)
        withContext(Dispatchers.IO) { audited.mark(uid, found.keys) }
    }

    private fun tileOf(key: Long): Long =
        AreaChunks.key(Math.floorDiv(AreaChunks.xOf(key), TILE) * TILE, Math.floorDiv(AreaChunks.zOf(key), TILE) * TILE)

    /**
     * Logs what was found in [chunk], but for the places history already knows of.
     */
    private suspend fun record(world: WorldId, chunk: Long, finds: List<ChunkAudit.Find>, millis: Long) {
        if (finds.isEmpty()) return
        val [x, z] = AreaChunks.xOf(chunk) to AreaChunks.zOf(chunk)
        val known = HashSet<BlockPos>()
        for ((val at, val subject) in worldLog.query(LookupFilter(region = LookupRegion(world, x, x, z, z), limit = Int.MAX_VALUE))) {
            if (subject is ChangeSubject.Block) known += at
        }
        val edits = finds
            .map { BlockEdit(BlockPos(world, it.x, it.y, it.z), BlockShape(BlockDataKey(it.was)), BlockShape(BlockDataKey(it.now))) }
            .filter { it.at !in known && !ignored.edit(it) }
        for ([action, cells] in edits.groupBy(::actionOf)) {
            val batch = BlockEdits(action, CauseKind.PREDATES, null, millis, cells)
            unit.atomically { worldCapture.record(batch) }
        }
    }

    private fun actionOf(edit: BlockEdit): ActionKind = when {
        isAir(edit.before.data.value) -> ActionKind.BLOCK_PLACE
        isAir(edit.after.data.value) -> ActionKind.BLOCK_BREAK
        else -> ActionKind.BLOCK_CHANGE
    }

    private fun isAir(data: String): Boolean = AirBlock.entries.any { it.id == data.substringBefore('[') }

    companion {
        // Chunks made together: the surrounding ring is paid for once per tile
        private const val TILE = 4
        private const val BORN_EVERY = 5_000L
        private const val MAX_CHUNKS = 1024
        private val LANES = Runtime.getRuntime().availableProcessors().let { (it / 2).coerceIn(1, 4) }

        /**
         * `null` on a server that makes its chunks in another way. What was looked at is kept in [folder].
         */
        public fun of(logger: Logger, folder: Path, build: (SectionHandles, Genesis, AuditedChunks) -> GenesisAudit): GenesisAudit? {
            val handles = runCatching { SectionHandles() }.getOrNull() ?: return null
            val genesis = runCatching { Genesis(handles) }.getOrElse { failure ->
                logger.warning(
                    "Changes made before Tracel are not looked for: " +
                            "this server makes chunks where Tracel does not look (${failure.messageOrName()}).",
                )
                return null
            }
            val audited = AuditedChunks(folder)
            return build(handles, genesis, audited)
        }
    }
}
