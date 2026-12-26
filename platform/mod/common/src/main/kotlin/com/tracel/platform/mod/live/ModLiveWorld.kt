package com.tracel.platform.mod.live

import com.tracel.api.item.GameItem
import com.tracel.api.mod.stack
import com.tracel.engine.common.io.awaitOrNull
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.packPair
import com.tracel.engine.rollback.structure.ChunkHold
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.common.rollback.world.Box
import com.tracel.platform.common.rollback.world.LiveBlock
import com.tracel.platform.common.rollback.world.LiveEntity
import com.tracel.platform.common.rollback.world.LivePlayer
import com.tracel.platform.common.rollback.world.LiveServer
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.mod.capture.block.BlockShapes
import com.tracel.platform.mod.item.itemOf
import com.tracel.platform.mod.item.stackOf
import com.tracel.platform.mod.mixin.access.ChunkMapAccess
import com.tracel.platform.mod.server.worldId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.TicketType
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.ExperienceOrb
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.level.chunk.storage.SerializableChunkData
import net.minecraft.world.level.dimension.DimensionType
import net.minecraft.world.level.gamerules.GameRules
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.nio.file.Path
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
private const val SPREAD = 0.25

/**
 * The running server for a restore.
 */
internal class ModLiveServer(private val server: MinecraftServer, private val guard: SelfManagedWorldGuard) : LiveServer {
    private val known = ConcurrentHashMap<ServerLevel, LiveWorld>()
    override val worlds: List<LiveWorld> get() = server.allLevels.map(::live)
    override val players: List<UUID> get() = server.playerList.players.map { it.uuid }

    override fun world(id: WorldId): LiveWorld? = server.allLevels.firstOrNull { it.worldId == id }?.let(::live)

    private fun live(level: ServerLevel) = known.computeIfAbsent(level) { ModLiveWorld(it, guard) }

    override fun entity(id: UUID): LiveEntity? = server.allLevels.firstNotNullOfOrNull { it.getEntity(id) }?.live(guard)
    override fun player(id: UUID): LivePlayer? = server.playerList.getPlayer(id)?.let { ModLivePlayer(it, guard) }
    override fun stack(item: ItemKey): Stack? = itemOf(item)?.let { ModStack(ItemStack(it)) }
    override fun stack(form: ByteArray): Stack = ModStack(stackOf(form))
    override fun stack(item: GameItem): Stack = ModStack(item.stack.copy())
}

/**
 * A world of the game for a restore.
 */
internal class ModLiveWorld(override val level: ServerLevel, private val guard: SelfManagedWorldGuard) : LiveWorld {
    override val id: WorldId = level.worldId
    override val minY: Int = level.minY
    override val maxY: Int = level.maxY + 1
    override val keepsFire: Boolean get() = level.gameRules.get(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER) == 0
    override val folder: Path get() = DimensionType.getStorageFolder(level.dimension(), level.server.getWorldPath(LevelResource.ROOT))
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

    override fun blockAt(x: Int, y: Int, z: Int): LiveBlock = ModLiveBlock(level, BlockPos(x, y, z), guard)

    override fun shapeOf(x: Int, y: Int, z: Int, state: Any, tile: Any): BlockShape =
        BlockShapes.of(state as BlockState, tile as BlockEntity)

    override fun entitiesIn(cx: Int, cz: Int): List<LiveEntity> {
        val x = (cx shl 4).toDouble()
        val z = (cz shl 4).toDouble()
        return level.getEntities(null, AABB(x, minY - BEYOND, z, x + 16, maxY + BEYOND, z + 16))
            .filter { it.chunkPosition() == ChunkPos(cx, cz) }
            .map { it.live(guard) }
    }

    override fun entitiesIn(box: Box): List<LiveEntity> =
        level.getEntities(null, AABB(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)).map { it.live(guard) }

    override fun surfaceAt(x: Int, z: Int): Int = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1

    override fun spawn(shape: EntityShape, entity: UUID, keepCargo: Boolean, resurrect: Boolean): LiveEntity? =
        guard.whileRestoring { shape.spawnInto(level, entity, keepCargo, resurrect) }?.live(guard)

    override fun drop(stack: Stack, at: Place, still: Boolean): LiveEntity {
        fun spread() = if (still) 0.0 else level.random.nextDouble() * 2 * SPREAD - SPREAD
        val item = ItemEntity(level, at.x + spread(), at.y + spread(), at.z + spread(), stack.native)
        if (still) item.deltaMovement = Vec3.ZERO
        item.setDefaultPickUpDelay()
        guard.whileRestoring { level.addFreshEntity(item) }
        return item.live(guard)
    }

    override fun dropExperience(points: Int, at: Place): LiveEntity {
        val orb = ExperienceOrb(level, at.x, at.y, at.z, points)
        guard.whileRestoring { level.addFreshEntity(orb) }
        return orb.live(guard)
    }

    override fun unshoulder(entity: UUID, x: Double, y: Double, z: Double): Boolean = unshoulder(level, entity, Vec3(x, y, z))

    override fun stateOf(data: String): Any? = BlockStates.of(data)
    override fun textOf(state: Any): String = BlockStateParser.serialize(state as BlockState)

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

private fun Entity.live(guard: SelfManagedWorldGuard): LiveEntity =
    if (this is ServerPlayer) ModLivePlayer(this, guard) else ModLiveEntity(this, guard)
