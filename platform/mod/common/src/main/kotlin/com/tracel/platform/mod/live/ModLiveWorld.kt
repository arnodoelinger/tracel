package com.tracel.platform.mod.live

import com.tracel.platform.mod.server.worldName
import com.tracel.engine.common.io.awaitOrNull
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.packPair
import com.tracel.engine.rollback.structure.ChunkHold
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.rollback.world.LiveEntity
import com.tracel.platform.common.rollback.world.LivePlayer
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.game.live.GameLiveServer
import com.tracel.platform.game.live.GameLiveWorld
import com.tracel.platform.game.worldId
import com.tracel.platform.mod.mixin.access.ChunkMapAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.minecraft.core.SectionPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.TicketType
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.level.chunk.storage.SerializableChunkData
import net.minecraft.world.phys.AABB
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

// So far a chunk keeps ticking, as one with a plugin's ticket does on Paper
private const val HELD_RADIUS = 2
private const val ENTITIES_WAIT_MILLIS = 10_000L
private const val ENTITIES_ASK_MILLIS = 50L

// Entities may be far above and below the blocks
private const val BEYOND = 512.0

/**
 * The running server for a restore.
 */
internal class ModLiveServer(private val server: MinecraftServer, private val guard: SelfManagedWorldGuard) : GameLiveServer() {
    private val known = ConcurrentHashMap<ServerLevel, ModLiveWorld>()
    override val worlds: List<LiveWorld> get() = server.allLevels.map(::live)
    override val players: List<UUID> get() = server.playerList.players.map { it.uuid }

    override fun world(id: WorldId): LiveWorld? = server.allLevels.firstOrNull { it.worldId == id }?.let(::live)

    private fun live(level: ServerLevel) = known.computeIfAbsent(level) { ModLiveWorld(it, guard) }

    override fun entity(id: UUID): LiveEntity? = server.allLevels.firstNotNullOfOrNull { level -> level.getEntity(id)?.let(live(level)::live) }

    override fun player(id: UUID): LivePlayer? = server.playerList.getPlayer(id)?.let { live(it.level()).player(it) }
}

/**
 * A world of the game for a restore.
 */
internal class ModLiveWorld(level: ServerLevel, guard: SelfManagedWorldGuard) : GameLiveWorld(level, guard) {
    override val name: String get() = level.worldName
    override val loadedChunks: List<Long>
        get() = (level.chunkSource.chunkMap as ChunkMapAccess).`tracel$visible`().values
            .filter { it.latestChunk is LevelChunk }.map { packPair(it.pos.x, it.pos.z) }
    private val holds = ConcurrentHashMap<Long, Int>()
    private val ticketed = HashSet<Long>()

    companion {
        private val TICKET = TicketType(0L, TicketType.FLAG_LOADING or TicketType.FLAG_SIMULATION)
    }

    override fun owns(cx: Int, cz: Int): Boolean = level.server.isSameThread

    override fun isLoaded(cx: Int, cz: Int): Boolean =
        level.chunkSource.getChunkNow(cx, cz) != null && level.areEntitiesLoaded(ChunkPos.pack(cx, cz))

    // The game waits for a chunk its own thread asks for,
    // and tells what is loaded to that thread alone.
    override suspend fun load(cx: Int, cz: Int): Boolean = withContext(Dispatchers.Default) {
        // A server that stops waits until nobody asks for chunks
        if (!level.server.isRunning) throw CancellationException("The server is stopping.")
        val main = level.server.asCoroutineDispatcher()
        val hold = withContext(main) { if (isLoaded(cx, cz)) null else hold(cx, cz) } ?: return@withContext true
        try {
            val chunk = level.chunkSource.getChunkFuture(cx, cz, ChunkStatus.FULL, true).awaitOrNull()
            // Its entities come from another file
            val _ = withTimeoutOrNull(ENTITIES_WAIT_MILLIS.milliseconds) {
                while (!withContext(main) { level.areEntitiesLoaded(ChunkPos.pack(cx, cz)) }) delay(ENTITIES_ASK_MILLIS.milliseconds)
            }
            chunk?.isSuccess == true
        } finally {
            hold.release()
        }
    }

    override fun loadMade(cx: Int, cz: Int): CompletableFuture<Boolean> {
        val at = ChunkPos(cx, cz)
        val chunks = level.chunkSource
        return CompletableFuture.supplyAsync({ chunks.getChunkNow(cx, cz) != null }, level.server).thenCompose { here ->
            if (here) CompletableFuture.completedFuture(true)
            else chunks.chunkMap.read(at).thenComposeAsync({ saved -> loadSaved(at, saved.orElse(null)) }, level.server)
        }
    }

    private fun loadSaved(at: ChunkPos, saved: CompoundTag?): CompletableFuture<Boolean> {
        val made = saved != null && SerializableChunkData.getChunkStatusFromTag(saved) == ChunkStatus.FULL
        if (!made) return CompletableFuture.completedFuture(false)
        val hold = hold(at.x, at.z)
        return level.chunkSource.getChunkFuture(at.x, at.z, ChunkStatus.FULL, true)
            .thenApplyAsync({ it.isSuccess }, level.server)
            .whenComplete { _, _ -> hold.release() }
    }

    override fun hold(cx: Int, cz: Int): ChunkHold {
        val at = ChunkPos(cx, cz)
        count(at, 1)
        return ChunkHold { count(at, -1) }
    }

    // The game keeps one ticket per chunk, however many ask for it,
    // and only its own thread may touch those.
    private fun count(at: ChunkPos, by: Int) {
        val _ = holds.merge(at.pack(), by) { many, more -> (many + more).takeIf { it != 0 } }
        if (level.server.isSameThread) ticket(at) else level.server.execute { ticket(at) }
    }

    private fun ticket(at: ChunkPos) {
        val key = at.pack()
        when {
            holds.containsKey(key) == key in ticketed -> Unit
            ticketed.add(key) -> level.chunkSource.addTicketWithRadius(TICKET, at, HELD_RADIUS)
            else -> {
                ticketed -= key
                level.chunkSource.removeTicketWithRadius(TICKET, at, HELD_RADIUS)
            }
        }
    }

    override fun entitiesIn(cx: Int, cz: Int): List<LiveEntity> {
        val x = (cx shl 4).toDouble()
        val z = (cz shl 4).toDouble()
        return level.getEntities(null, AABB(x, minY - BEYOND, z, x + 16, maxY + BEYOND, z + 16))
            .filter { it.chunkPosition() == ChunkPos(cx, cz) }
            .map(::live)
    }

    override fun resend(cx: Int, cz: Int) {
        val chunk = level.chunkSource.getChunkNow(cx, cz) ?: return
        val watching = level.chunkSource.chunkMap.getPlayers(chunk.pos, false)
        if (watching.isEmpty()) return
        val packet = ClientboundLevelChunkWithLightPacket(chunk, level.lightEngine, null, null)
        for (player in watching) player.connection.send(packet)
    }

    // What the game does for every block it sets itself
    override fun relight(cx: Int, cz: Int, cells: IntArray, from: Int, until: Int) {
        val chunk = level.chunkSource.getChunkNow(cx, cz) ?: return
        val light = level.chunkSource.lightEngine
        var told = Int.MIN_VALUE
        for (i in from..<until) {
            val x = cells[i] and 15
            val z = cells[i] shr 4 and 15
            val y = cells[i] shr 8
            val section = y shr 4
            if (section != told) {
                light.updateSectionStatus(SectionPos.of(cx, section, cz), chunk.getSection(chunk.getSectionIndexFromSectionY(section)).hasOnlyAir())
                told = section
            }
            val _ = chunk.skyLightSources.update(chunk, x, y, z)
        }
        light.checkBlock(LightBatch(cx, cz, cells.copyOfRange(from, until)))
    }
}
