package com.tracel.api.addon

import com.tracel.api.Experimental
import com.tracel.api.item.GameItem
import com.tracel.api.world.NamespacedName

/**
 * Sees custom blocks for what they are.
 *
 * Called from any thread, lookups render wherever they please.
 *
 * A lens reads the state it is given, never the world.
 *
 * @since 1.0.x
 */
@Experimental
public interface BlockLens {
    /**
     * The custom block [state], as `minecraft:note_block[note=3]`, stands for, or `null` for a plain one.
     *
     * @param state the block data, as history keeps it.
     */
    public fun name(state: String): NamespacedName?

    /**
     * The state custom block [name] is made of, or `null` when this lens does not know it.
     *
     * @param name the custom block to look up.
     */
    public fun state(name: NamespacedName): String?
}

/**
 * Sees custom items for what they are: `itemsadder:ruby` instead of a paper
 * with a model number.
 *
 * Lookups show the name, and `i:itemsadder:ruby` finds every stack the lens calls that,
 * renamed or not.
 *
 * Called from any thread, with a copy of the stack as history keeps it; a lens reads it
 * and nothing else.
 *
 * @since 1.0.x
 */
@Experimental
public interface ItemLens {
    /**
     * The custom item [item] is, or `null` for a plain one.
     *
     * @param item a copy of the stack.
     */
    public fun name(item: GameItem): NamespacedName?
}

/**
 * Where lenses are registered.
 *
 * @since 1.0.x
 */
@Experimental
public interface Lenses {
    /**
     * Registers [lens] until the addon is disabled.
     *
     * When two lenses know a block, the first registered wins.
     *
     * @param lens the lens to register.
     */
    public fun block(lens: BlockLens)

    /**
     * Registers [lens] until the addon is disabled.
     *
     * When two lenses know an item, the first registered wins.
     *
     * @param lens the lens to register.
     */
    public fun item(lens: ItemLens)
}
