package com.tracel.api.actor

import com.tracel.api.world.BlockPlace
import com.tracel.api.world.NamespacedName
import com.tracel.api.addon.ActorKinds
import java.util.*

/**
 * Who did something.
 *
 * It's never a live [Player], but an ID, so it can cross threads and outlive a logout.
 *
 * @since 1.0.x
 */
public sealed interface Actor {
    /**
     * A player, online or not.
     *
     * @property uuid ID of the player.
     */
    public data class Player(public val uuid: UUID) : Actor

    /**
     * Any other entity: a creeper, a villager, a minecart.
     *
     * @property uuid ID of the entity.
     */
    public data class Entity(public val uuid: UUID) : Actor

    /**
     * A block doing the work: a hopper, a dispenser, a piston.
     *
     * @property place where the block is.
     */
    public data class Block(public val place: BlockPlace) : Actor

    /**
     * A plugin acting on its own, shown in lookups as `name (plugin)`.
     *
     * @property name the plugin's name, without the `(plugin)`.
     */
    public data class Plugin(public val name: String) : Actor

    /**
     * Something an addon defined: an NPC, a town, a bot. [kind] names the addon's actor kind.
     *
     * @property kind the actor kind, in the addon's namespace.
     * @property id the one actor of that kind.
     *
     * @see ActorKinds
     */
    public data class Addon(public val kind: NamespacedName, public val id: String) : Actor

    /**
     * Nobody: fire, water, growth, the world being the world.
     */
    public data object Natural : Actor
}
