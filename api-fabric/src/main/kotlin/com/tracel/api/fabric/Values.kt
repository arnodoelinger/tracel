@file:JvmName("TracelFabric")
@file:JvmMultifileClass

package com.tracel.api.fabric

import com.tracel.api.Unstable
import com.tracel.api.actor.Actor
import com.tracel.api.actor.PlayerMode
import com.tracel.api.item.GameItem
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.GameType
import net.minecraft.world.level.Level
import java.util.*
import java.util.concurrent.ConcurrentHashMap

private val ids = ConcurrentHashMap<ResourceKey<Level>, UUID>()

/**
 * What `Tracel` knows this world by. The game has no ID for it, so it is made of the name.
 *
 * @since 1.0.x
 */
@Unstable
public val ServerLevel.id: UUID
    get() = ids.computeIfAbsent(dimension()) { UUID.nameUUIDFromBytes("${it.identifier()}".toByteArray()) }

/**
 * Where the block [at] of this world is.
 *
 * @since 1.0.x
 */
@Unstable
public fun ServerLevel.place(at: BlockPos): BlockPlace = BlockPlace(
    world = id,
    x = at.x,
    y = at.y,
    z = at.z,
)

/**
 * All of this world.
 *
 * @since 1.0.x
 */
@Unstable
public val ServerLevel.area: LookupArea get() = LookupArea.World(id)

/**
 * Every world of this server.
 *
 * @since 1.0.x
 */
@Unstable
public val MinecraftServer.area: LookupArea get() = LookupArea.Server

/**
 * This entity as an [Actor].
 *
 * @since 1.0.x
 */
@Unstable
public val Entity.actor: Actor get() = if (this is ServerPlayer) Actor.Player(uuid) else Actor.Entity(uuid)

/**
 * This stack as `Tracel` takes it.
 *
 * @since 1.0.x
 */
@Unstable
public val ItemStack.game: GameItem get() = GameItem(this)

/**
 * The stack inside.
 *
 * @since 1.0.x
 */
@Unstable
public val GameItem.stack: ItemStack get() = native as ItemStack

/**
 * The same mode in the game.
 *
 * @since 1.0.x
 */
@Unstable
public val PlayerMode.game: GameType
    get() = when (this) {
        PlayerMode.SURVIVAL -> GameType.SURVIVAL
        PlayerMode.CREATIVE -> GameType.CREATIVE
        PlayerMode.ADVENTURE -> GameType.ADVENTURE
        PlayerMode.SPECTATOR -> GameType.SPECTATOR
    }
