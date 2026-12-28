package com.tracel.platform.paper.live

import com.tracel.engine.common.io.awaitOrNull
import com.tracel.engine.common.io.orLog
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.packPair
import com.tracel.engine.rollback.structure.ChunkHold
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.rollback.world.LiveEntity
import com.tracel.platform.common.rollback.world.LivePlayer
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.util.runtime.Tried
import com.tracel.platform.game.live.GameLiveServer
import com.tracel.platform.game.live.GameLiveWorld
import com.tracel.platform.paper.server.handle
import org.bukkit.Bukkit
import org.bukkit.World
import org.bukkit.plugin.Plugin
import java.nio.file.Path
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * The running `Paper` server for a restore.
 */
internal class PaperLiveServer(private val plugin: Plugin, private val guard: SelfManagedWorldGuard) : GameLiveServer() {
    private val known = ConcurrentHashMap<World, PaperLiveWorld>()
    override val worlds: List<LiveWorld> get() = Bukkit.getWorlds().map(::live)
    override val players: List<UUID> get() = Bukkit.getOnlinePlayers().map { it.uniqueId }

    override fun world(id: WorldId): LiveWorld? = Bukkit.getWorld(id.uuid)?.let(::live)
    override fun entity(id: UUID): LiveEntity? = Bukkit.getEntity(id)?.let { live(it.world).live(it.handle) }
    override fun player(id: UUID): LivePlayer? = Bukkit.getPlayer(id)?.let { live(it.world).player(it.handle) }

    private fun live(world: World) = known.computeIfAbsent(world) { PaperLiveWorld(it, plugin, guard) }
}

/**
 * A world of `Paper` for a restore. `Folia` ticks its chunks on many threads.
 */
internal class PaperLiveWorld(
    private val world: World,
    private val plugin: Plugin,
    guard: SelfManagedWorldGuard,
) : GameLiveWorld(world.handle, guard) {
    override val name: String get() = world.name
    override val folder: Path get() = world.worldPath
    override val loadedChunks: List<Long> get() = world.loadedChunks.map { packPair(it.x, it.z) }

    override fun owns(cx: Int, cz: Int): Boolean =
        runCatching { Bukkit.isOwnedByCurrentRegion(world, cx, cz) }.getOrDefault(false)

    override fun isLoaded(cx: Int, cz: Int): Boolean = runCatching { world.isChunkLoaded(cx, cz) }.getOrDefault(false)
    override suspend fun load(cx: Int, cz: Int): Boolean = world.getChunkAtAsync(cx, cz).awaitOrNull() != null

    override fun loadMade(cx: Int, cz: Int): CompletableFuture<Boolean> =
        world.getChunkAtAsync(cx, cz, false).thenApply { it != null }

    override fun hold(cx: Int, cz: Int): ChunkHold? {
        if (!runCatching { world.addPluginChunkTicket(cx, cz, plugin) }.getOrDefault(false)) return null
        return ChunkHold { runCatching { world.removePluginChunkTicket(cx, cz, plugin) }.orLog(Tried.CHUNK, "$cx, $cz") }
    }

    // Asking for them is what loads them
    override fun entitiesIn(cx: Int, cz: Int): List<LiveEntity> = world.getChunkAt(cx, cz).entities.map { live(it.handle) }

    @Suppress("DEPRECATION")
    override fun resend(cx: Int, cz: Int) {
        val _ = world.refreshChunk(cx, cz)
    }

    override fun relight(cx: Int, cz: Int, cells: IntArray, from: Int, until: Int) = Unit
}
