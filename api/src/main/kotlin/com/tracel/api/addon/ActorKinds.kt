package com.tracel.api.addon

import com.tracel.api.Experimental
import com.tracel.api.actor.Actor
import com.tracel.api.world.NamespacedName

/**
 * A kind of actor the addon brings: a `Citizens` NPC, a town, a bot.
 *
 * @since 1.0.x
 */
@Experimental
public interface ActorKind {
    /**
     * What it is called; its namespace is the addon's ID.
     */
    public val name: NamespacedName

    /**
     * How lookups name actor [id], or `null` to show [id] itself.
     *
     * @param id the actor, as the addon spelled it.
     *
     * @return a name to show.
     */
    public fun display(id: String): String?
}

/**
 * An [ActorKind] once registered.
 *
 * @since 1.0.x
 */
@Experimental
public interface RegisteredActorKind {
    /**
     * What was registered.
     */
    public val kind: ActorKind

    /**
     * Actor [id] of this kind, for `by = ...`.
     *
     * @param id the actor, however the addon spells it; keep the spelling, history does.
     */
    public operator fun get(id: String): Actor.Addon
}

/**
 * Where actor kinds are registered.
 *
 * @since 1.0.x
 */
@Experimental
public interface ActorKinds {
    /**
     * Registers [kind] until the addon is disabled.
     *
     * What its actors did stays after that, shown as `unknown <name>`.
     *
     * A name outside the addon's namespace, or one taken, throws.
     *
     * @param kind the kind to register.
     *
     * @return a handle to name its actors with.
     *
     * @throws IllegalArgumentException when the name is taken or outside the addon's namespace.
     */
    public fun register(kind: ActorKind): RegisteredActorKind
}
