package com.tracel.platform.paper.bukkit.live

import com.tracel.api.item.GameItem
import com.tracel.api.paper.stack
import com.tracel.engine.common.io.awaitOrNull
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.packPair
import com.tracel.engine.rollback.structure.ChunkHold
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.common.rollback.world.Box
import com.tracel.platform.common.rollback.world.LiveBlock
import com.tracel.platform.common.rollback.world.LiveEntity
import com.tracel.platform.common.rollback.world.LivePlayer
import com.tracel.platform.common.rollback.world.LiveServer
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.bukkit.bridge.block.toShape
import com.tracel.platform.paper.bukkit.bridge.entity.ShoulderAdapter
import com.tracel.platform.paper.bukkit.bridge.entity.spawnInto
import com.tracel.platform.paper.bukkit.server.ServerStates
import com.tracel.platform.paper.bukkit.world.playerOf
import com.tracel.platform.paper.bukkit.world.releaseTicket
import com.tracel.platform.paper.bukkit.world.worldOf
import com.tracel.platform.paper.cartridges.hazard.keepsFire
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.Entity
import org.bukkit.entity.ExperienceOrb
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * The running `Paper` server for a restore.
 */
internal class PaperLiveServer(private val plugin: Plugin) : LiveServer {
    private val known = ConcurrentHashMap<World, LiveWorld>()
    override val worlds: List<LiveWorld> get() = Bukkit.getWorlds().map(::live)
    override val players: List<UUID> get() = Bukkit.getOnlinePlayers().map { it.uniqueId }

    override fun world(id: WorldId): LiveWorld? = worldOf(id)?.let(::live)

    private fun live(world: World) = known.computeIfAbsent(world) { PaperLiveWorld(it, plugin) }

    override fun entity(id: UUID): LiveEntity? = Bukkit.getEntity(id)?.live(plugin)
    override fun player(id: UUID): LivePlayer? = playerOf(id)?.let { PaperLivePlayer(it, plugin) }

    override fun stack(item: ItemKey): Stack? =
        Material.getMaterial(item.material)?.takeIf { it.isItem }?.let { PaperStack(ItemStack(it)) }

    override fun stack(form: ByteArray): Stack? = PaperStack(ItemStack.deserializeBytes(form))
    override fun stack(item: GameItem): Stack = PaperStack(item.stack.clone())
}

/**
 * A `Bukkit` world for a restore.
 */
internal class PaperLiveWorld(private val world: World, private val plugin: Plugin) : LiveWorld {
    override val id: WorldId = WorldId(world.uid)
    override val minY: Int = world.minHeight
    override val maxY: Int = world.maxHeight
    override val level: Any = ServerStates.levelOf(world)
    override val keepsFire: Boolean get() = world.keepsFire()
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
        return ChunkHold { world.releaseTicket(cx, cz, plugin) }
    }

    override fun blockAt(x: Int, y: Int, z: Int): LiveBlock = PaperLiveBlock(world.getBlockAt(x, y, z))

    override fun shapeOf(x: Int, y: Int, z: Int, state: Any, tile: Any): BlockShape =
        ServerStates.tileOf(world, x, y, z, state, tile).toShape()

    // Asking for them is what loads them
    override fun entitiesIn(cx: Int, cz: Int): List<LiveEntity> = world.getChunkAt(cx, cz).entities.map { it.live(plugin) }

    override fun entitiesIn(box: Box): List<LiveEntity> =
        world.getNearbyEntities(BoundingBox(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)).map { it.live(plugin) }

    override fun surfaceAt(x: Int, z: Int): Int = world.getHighestBlockYAt(x, z)

    override fun spawn(shape: EntityShape, entity: UUID, keepCargo: Boolean, resurrect: Boolean): LiveEntity? =
        shape.spawnInto(world, entity, keepCargo, resurrect)?.live(plugin)

    override fun drop(stack: Stack, at: Place, still: Boolean): LiveEntity {
        val location = Location(world, at.x, at.y, at.z)
        val item = if (still) world.dropItem(location, stack.bukkit) { it.velocity = Vector() }
        else world.dropItemNaturally(location, stack.bukkit)
        return item.live(plugin)
    }

    override fun dropExperience(points: Int, at: Place): LiveEntity =
        world.spawn(Location(world, at.x, at.y, at.z), ExperienceOrb::class.java) { it.experience = points }.live(plugin)

    override fun unshoulder(entity: UUID, x: Double, y: Double, z: Double): Boolean =
        ShoulderAdapter.takeOff(entity, Location(world, x, y, z))

    override fun stateOf(data: String): Any? = BlockDataCache.of(data)?.let(ServerStates::of)
    override fun textOf(state: Any): String = ServerStates.textOf(state)

    @Suppress("DEPRECATION")
    override fun resend(cx: Int, cz: Int) {
        val _ = world.refreshChunk(cx, cz)
    }

    override fun relight(cx: Int, cz: Int, cells: IntArray, from: Int, until: Int) = Unit
}

private fun Entity.live(plugin: Plugin): LiveEntity =
    if (this is Player) PaperLivePlayer(this, plugin) else PaperLiveEntity(this, plugin)
