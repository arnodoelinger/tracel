@file:JvmName("TracelPaper")
@file:JvmMultifileClass

package com.tracel.api.paper

import com.tracel.api.Unstable
import com.tracel.api.actor.Actor
import com.tracel.api.actor.PlayerMode
import com.tracel.api.item.GameItem
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/**
 * Where this block is.
 *
 * @since 1.0.x
 */
@Unstable
public val Block.place: BlockPlace get() = BlockPlace(
    world = world.uid,
    x = x,
    y = y,
    z = z,
)

/**
 * The block this location is in, or `null` without a world.
 *
 * @since 1.0.x
 */
@Unstable
public val Location.place: BlockPlace?
    get() = world?.let { world ->
        BlockPlace(
            world = world.uid,
            x = blockX,
            y = blockY,
            z = blockZ,
        )
    }

/**
 * Just this block.
 *
 * @since 1.0.x
 */
@Unstable
public val Block.area: LookupArea get() = LookupArea.of(place)

/**
 * All of this world.
 *
 * @since 1.0.x
 */
@Unstable
public val World.area: LookupArea get() = LookupArea.World(uid)

/**
 * Every world of this server.
 *
 * @since 1.0.x
 */
@Unstable
public val Server.area: LookupArea get() = LookupArea.Server

/**
 * This entity as an [Actor].
 *
 * @since 1.0.x
 */
@Unstable
public val Entity.actor: Actor get() = if (this is Player) Actor.Player(uniqueId) else Actor.Entity(uniqueId)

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
 * The same mode on `Paper`.
 *
 * @since 1.0.x
 */
@Unstable
public val PlayerMode.game: GameMode get() = when (this) {
    PlayerMode.SURVIVAL -> GameMode.SURVIVAL
    PlayerMode.CREATIVE -> GameMode.CREATIVE
    PlayerMode.ADVENTURE -> GameMode.ADVENTURE
    PlayerMode.SPECTATOR -> GameMode.SPECTATOR
}
