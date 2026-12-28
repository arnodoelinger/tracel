package com.tracel.platform.common.rollback.world

import com.tracel.api.item.GameItem
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.rollback.structure.ChunkHold
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.common.rollback.paste.PasteWorld
import com.tracel.platform.common.util.geometry.Place
import java.nio.file.Path
import java.util.*
import java.util.concurrent.CompletableFuture

/**
 * The running game, for putting back what was in it. One per platform.
 */
public interface LiveServer {
    /**
     * The world called [id], or `null` if it is not loaded.
     */
    public fun world(id: WorldId): LiveWorld?
    public val worlds: List<LiveWorld>

    /**
     * The entity called [id] in any world, or `null` if there is none now.
     */
    public fun entity(id: UUID): LiveEntity?

    /**
     * The player called [id], or `null` if they are offline.
     */
    public fun player(id: UUID): LivePlayer?
    public val players: List<UUID>

    /**
     * One [item] as it is new, or `null` if this version of the game has none.
     */
    public fun stack(item: ItemKey): Stack?

    /**
     * One of the item kept as [form].
     */
    public fun stack(form: ByteArray): Stack?
    public fun stack(item: GameItem): Stack
}

/**
 * One world of [LiveServer].
 */
public interface LiveWorld : PasteWorld {
    public val id: WorldId
    public val name: String
    public val minY: Int
    public val maxY: Int // The first height above it
    public val keepsFire: Boolean // No fire here spreads or burns out
    public val folder: Path // With the region files in it
    public val loadedChunks: List<Long> // By key

    public fun owns(cx: Int, cz: Int): Boolean

    public fun isLoaded(cx: Int, cz: Int): Boolean

    public suspend fun load(cx: Int, cz: Int): Boolean

    /**
     * Loads this chunk if it was ever made, or says it was not. Whoever waits goes on where the
     * chunk is ticked.
     */
    public fun loadMade(cx: Int, cz: Int): CompletableFuture<Boolean>

    public fun hold(cx: Int, cz: Int): ChunkHold?

    public fun blockAt(x: Int, y: Int, z: Int): LiveBlock

    /**
     * How a block of the game with [tile] in it would be written. It need not stand here.
     */
    public fun shapeOf(x: Int, y: Int, z: Int, state: Any, tile: Any): BlockShape

    public fun entitiesIn(cx: Int, cz: Int): List<LiveEntity>

    public fun entitiesIn(box: Box): List<LiveEntity>

    public fun surfaceAt(x: Int, z: Int): Int

    public fun spawn(shape: EntityShape, entity: UUID, keepCargo: Boolean, resurrect: Boolean): LiveEntity?

    public fun drop(stack: Stack, at: Place, still: Boolean): LiveEntity

    public fun dropExperience(points: Int, at: Place): LiveEntity

    public fun unshoulder(entity: UUID, x: Double, y: Double, z: Double): Boolean
}

/**
 * [LiveWorld.id] for Java, which cannot call the property itself.
 */
@JvmExposeBoxed("idOf")
internal fun worldIdOf(world: LiveWorld): WorldId = world.id
