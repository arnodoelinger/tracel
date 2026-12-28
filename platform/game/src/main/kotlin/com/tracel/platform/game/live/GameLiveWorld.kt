package com.tracel.platform.game.live

import com.tracel.api.item.GameItem
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.common.rollback.world.Box
import com.tracel.platform.common.rollback.world.LiveBlock
import com.tracel.platform.common.rollback.world.LiveEntity
import com.tracel.platform.common.rollback.world.LivePlayer
import com.tracel.platform.common.rollback.world.LiveServer
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.common.util.runtime.Warnings
import com.tracel.platform.game.BlockStates
import com.tracel.platform.game.block.BlockShapes
import com.tracel.platform.game.entity.spawnInto
import com.tracel.platform.game.host
import com.tracel.platform.game.item.itemOf
import com.tracel.platform.game.item.stackOf
import com.tracel.platform.game.item.strip
import com.tracel.platform.game.worldId
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.ExperienceOrb
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.dimension.DimensionType
import net.minecraft.world.level.gamerules.GameRules
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.nio.file.Path
import java.util.*
import java.util.logging.Logger

private val LOG = Logger.getLogger("com.tracel.GameLiveWorld")
private const val SPREAD = 0.25

/**
 * The running server for a restore.
 *
 * Where its worlds and entities are found is up to the platform.
 */
public abstract class GameLiveServer : LiveServer {
    override fun stack(item: ItemKey): Stack? = itemOf(item)?.let { GameStack(ItemStack(it)) }
    override fun stack(form: ByteArray): Stack? = GameStack(stackOf(form))
    override fun stack(item: GameItem): Stack = GameStack(host.stackOf(item).copy())
}

/**
 * A world of the game for a restore.
 *
 * How its chunks are loaded and kept is up to the platform.
 */
public abstract class GameLiveWorld(final override val level: ServerLevel, private val guard: SelfManagedWorldGuard) : LiveWorld {
    override val id: WorldId = level.worldId
    override val minY: Int = level.minY
    override val maxY: Int = level.maxY + 1
    override val keepsFire: Boolean get() = level.gameRules.get(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER) == 0
    override val folder: Path get() = DimensionType.getStorageFolder(level.dimension(), level.server.getWorldPath(LevelResource.ROOT))

    override fun blockAt(x: Int, y: Int, z: Int): LiveBlock = GameLiveBlock(level, BlockPos(x, y, z), guard)

    override fun shapeOf(x: Int, y: Int, z: Int, state: Any, tile: Any): BlockShape =
        BlockShapes.of(state as BlockState, tile as BlockEntity)

    override fun entitiesIn(box: Box): List<LiveEntity> =
        level.getEntities(null, AABB(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)).map(::live)

    override fun surfaceAt(x: Int, z: Int): Int = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1

    override fun spawn(shape: EntityShape, entity: UUID, keepCargo: Boolean, resurrect: Boolean): LiveEntity? = runCatching {
        var back: Entity? = null
        val _ = guard.whileRestoring {
            host.linking(entity) {
                back = shape.spawnInto(level, entity, resurrect) { if (!keepCargo) it.strip() }
                true
            }
        }
        back?.let(::live)
    }.getOrElse {
        Warnings.once(LOG, "spawn:${shape.type.value}") { "Could not restore a ${shape.type.value} (${it.messageOrName()})." }
        null
    }

    override fun drop(stack: Stack, at: Place, still: Boolean): LiveEntity {
        fun spread() = if (still) 0.0 else level.random.nextDouble() * 2 * SPREAD - SPREAD
        val item = ItemEntity(level, at.x + spread(), at.y + spread(), at.z + spread(), stack.native)
        if (still) item.deltaMovement = Vec3.ZERO
        item.setDefaultPickUpDelay()
        guard.whileRestoring { level.addFreshEntity(item) }
        return live(item)
    }

    override fun dropExperience(points: Int, at: Place): LiveEntity {
        val orb = ExperienceOrb(level, at.x, at.y, at.z, points)
        guard.whileRestoring { level.addFreshEntity(orb) }
        return live(orb)
    }

    override fun unshoulder(entity: UUID, x: Double, y: Double, z: Double): Boolean = unshoulder(level, entity, Vec3(x, y, z))

    override fun stateOf(data: String): Any? = BlockStates.of(data)

    override fun textOf(state: Any): String = BlockStateParser.serialize(state as BlockState)

    /**
     * [entity] of this world for a restore.
     */
    public fun live(entity: Entity): LiveEntity = if (entity is ServerPlayer) player(entity) else GameLiveEntity(entity, guard)

    public fun player(player: ServerPlayer): LivePlayer = GameLivePlayer(player, this, guard)
}
