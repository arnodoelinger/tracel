package com.tracel.platform.game

import com.tracel.api.item.GameItem
import com.tracel.engine.model.world.WorldId
import net.minecraft.core.RegistryAccess
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import java.util.*

@Volatile
public lateinit var host: Host

/**
 * What every platform has its own way of. All the rest is the same game.
 */
public interface Host {
    public val registries: RegistryAccess

    /**
     * What history knows the world [level] by.
     */
    public fun idOf(level: ServerLevel): WorldId

    /**
     * The stack of the game inside [item], not a copy.
     */
    public fun stackOf(item: GameItem): ItemStack

    /**
     * [stack] the way addons get it: of `Bukkit` on `Paper`, of the game in a mod.
     */
    public fun itemOf(stack: ItemStack): GameItem

    /**
     * The tick [level] is in, as its scheduled blocks count them.
     */
    public fun tickOf(level: ServerLevel): Long

    /**
     * Who left their mark on [entity] with [sign], or `null` if nobody did.
     */
    public fun makerOf(entity: Entity): UUID?

    /**
     * Marks [entity] as made by the player [by], or by nobody.
     */
    public fun sign(entity: Entity, by: UUID?)

    /**
     * Whether what [menu] shows is not real: a picture some plugin drew with items.
     *
     * @return `false` if [menu] is not real.
     */
    public fun isDrawn(menu: AbstractContainerMenu): Boolean

    /**
     * Whether [entity] is of the thread that asks.
     *
     * @return `false` if [entity] is gone
     */
    public fun owns(entity: Entity): Boolean

    /**
     * Whether [entity] is in the world, and its chunk is loaded.
     *
     * @return `false` if [entity] is gone.
     */
    public fun isHere(entity: Entity): Boolean

    /**
     * Runs [work] so many [ticks] on, on the thread that owns [entity] by then.
     *
     * @return `false` if [entity] is gone.
     */
    public fun later(entity: Entity, ticks: Long, work: () -> Unit)

    /**
     * Runs [work] on two entities.
     *
     * @return `false` if [other] is of another thread.
     */
    public fun linking(other: UUID?, work: () -> Boolean): Boolean

    /**
     * Moves [player] within their world, still looking the same way.
     *
     * @return `false` if something kept them.
     */
    public suspend fun move(player: ServerPlayer, to: Vec3): Boolean
}
