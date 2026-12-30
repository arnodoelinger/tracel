package com.tracel.api.addon

import com.tracel.api.Experimental
import com.tracel.api.item.GameItem
import com.tracel.api.item.ItemHolder
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.NamespacedName

/**
 * A kind of container the addon keeps: a backpack, a machine, an auction vault.
 * Give it slots to read and write, and `Tracel` works out the rest: what moved,
 * who moved it, and how to put it back.
 *
 * Example:
 * ```
 * object Backpacks : ItemHolderType<UUID> {
 *     override val name = NamespacedName("backpacks", "backpack")
 *     override fun encode(id: UUID) = id.toString()
 *     override fun decode(text: String) = runCatching { UUID.fromString(text) }.getOrNull()
 *     override fun read(id: UUID) = storage[id]?.toList()
 *     override fun write(id: UUID, slot: Int, item: GameItem?) { storage[id]?.set(slot, item) }
 * }
 * ```
 *
 * [I] is the addon's own ID type. History keeps it as [encode] spells it,
 * so that spelling must never change.
 *
 * @param I the addon's own ID type.
 *
 * @since 1.0.x
 */
@Experimental
public interface ItemHolderType<I : Any> {
    /**
     * What it is called; its namespace is the addon's ID.
     */
    public val name: NamespacedName

    /**
     * [id] as text, for history.
     *
     * Warning: never change this spelling, or history written before will
     * no longer find its containers.
     *
     * @param id the container to name.
     */
    public fun encode(id: I): String

    /**
     * What [encode] wrote, or `null` for text that names nothing any more.
     *
     * @param text what history holds.
     */
    public fun decode(text: String): I?

    /**
     * Its slots as they are now, empty ones `null`; `null` for a holder that is gone.
     *
     * @param id the container to read.
     *
     * @return one entry for each slot.
     */
    public fun read(id: I): List<GameItem?>?

    /**
     * Puts [item] into [slot], or empties it for `null`.
     *
     * @param id the container to change.
     * @param slot index into what [read] gives.
     * @param item what to put there, its count included.
     */
    public fun write(id: I, slot: Int, item: GameItem?)

    /**
     * Where it lives: `Tracel` calls [read] and [write] on the region thread that owns
     * this block, or on the global one for `null`.
     *
     * @param id the container to find.
     */
    public fun place(id: I): BlockPlace? = null
}

/**
 * An [ItemHolderType] once registered.
 *
 * @since 1.0.x
 */
@Experimental
public interface RegisteredHolder<I : Any> {
    /**
     * What was registered.
     */
    public val type: ItemHolderType<I>

    /**
     * Holder [id], as history names it: for `recorder.watching` and for reading item flows.
     *
     * @param id the container to name.
     */
    public operator fun get(id: I): ItemHolder.Custom

    /**
     * The ID [holder] stands for, or `null` when it is not one of these.
     *
     * @param holder any addon's container.
     */
    public fun idOf(holder: ItemHolder.Custom): I?
}

/**
 * Where holder types are registered.
 *
 * @since 1.0.x
 */
@Experimental
public interface HolderTypes {
    /**
     * Registers [type] until the addon is disabled.
     *
     * A name outside the addon's namespace, or one taken, throws.
     *
     * @param type the type to register.
     *
     * @return a handle to name its containers with.
     *
     * @throws IllegalArgumentException when the name is taken or outside the addon's namespace.
     */
    public fun <I : Any> register(type: ItemHolderType<I>): RegisteredHolder<I>
}
