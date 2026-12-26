package com.tracel.platform.common.rollback.world

import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.EntityTypeKey
import com.tracel.platform.common.rollback.items.Slots
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.common.util.geometry.Place
import java.util.*

internal const val FALLING_BLOCK: String = "minecraft:falling_block"
internal const val SNOW_GOLEM: String = "minecraft:snow_golem"
internal const val PAINTING: String = "minecraft:painting"
internal const val PARROT: String = "minecraft:parrot"

/**
 * An entity in the world now, for the thread that owns it.
 */
public interface LiveEntity {
    public val id: UUID
    public val type: EntityTypeKey
    public val place: Place
    public val at: BlockPos get() = place.block
    public val box: Box
    public val shape: EntityShape // Without what it carries
    public val hangs: Boolean // On a block: a painting, a frame
    public val isHere: Boolean // Not removed, and its chunk is loaded
    public val isOurs: Boolean // Of the thread that asks
    public val isPile: Boolean
    public var pile: Stack?
    public var points: Long?
    public val slots: Slots?
    public var hasChest: Boolean?
    public val chestSize: Int // How many of its last slots are in that chest
    public val tiedTo: UUID?

    /**
     * Shows everyone near what it wears and holds now.
     */
    public fun showSlots()

    /**
     * Everything the ledger keeps for it.
     */
    public fun carried(): List<Stack>

    /**
     * Takes all that away.
     */
    public fun strip()

    /**
     * Takes it out of the world. It leaves nothing behind.
     */
    public fun remove()

    /**
     * Ties it to [holder], or unties it.
     *
     * @return `false` if the holder is not in the world yet.
     */
    public fun tie(holder: UUID?): Boolean

    /**
     * Puts it on [vehicle], or gets it off.
     *
     * @return `false` if the vehicle is not in the world yet.
     */
    public fun seat(vehicle: UUID?): Boolean

    /**
     * Runs [work] so many [ticks] on, on the thread that owns it by then,
     * unless it is gone.
     */
    public fun later(ticks: Long, work: () -> Unit)
}

/**
 * Somebody online.
 */
public interface LivePlayer : LiveEntity {
    public val world: LiveWorld
    public val stash: Slots // The ender chest
    public val hands: List<Slots> // The cursor, the open grid, the inputs of an open anvil
    public val isDead: Boolean
    public val isAway: Boolean // Dead or only watching
    public val isFlying: Boolean
    public val fallDistance: Double

    /**
     * Gives them experience, or takes it.
     *
     * @return how much of it they no longer had.
     */
    public fun addExperience(points: Long): Long

    /**
     * Moves them, still looking the same way. They neither burn nor fall after it.
     */
    public suspend fun move(x: Double, y: Double, z: Double)

    /**
     * Writes them to disk now, or a crash would give them back what was taken.
     */
    public fun save()
}

internal val EntityTypeKey.short: String get() = value.substringAfter(':')
