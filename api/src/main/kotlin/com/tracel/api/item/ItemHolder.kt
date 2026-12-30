package com.tracel.api.item

import com.tracel.api.world.BlockPlace
import com.tracel.api.world.NamespacedName
import com.tracel.api.addon.ItemHolderType
import java.util.*

/**
 * Where items sat before or after an item flow.
 *
 * @since 1.0.x
 */
public sealed interface ItemHolder {
    /**
     * A container block: a chest, a furnace, a hopper.
     *
     * @property place where the block is.
     */
    public data class Container(public val place: BlockPlace) : ItemHolder

    /**
     * The block itself, as the item it breaks into.
     *
     * @property place where the block is.
     */
    public data class PlacedBlock(public val place: BlockPlace) : ItemHolder

    /**
     * A player's inventory; [stash] for the private one kept apart from it.
     *
     * @property uuid ID of the player.
     * @property stash whether it is the private one, the ender chest.
     */
    public data class Player(public val uuid: UUID, public val stash: Boolean = false) : ItemHolder

    /**
     * An entity's inventory: a cart's cargo, a llama's chest.
     *
     * @property uuid ID of the entity.
     */
    public data class Entity(public val uuid: UUID) : ItemHolder

    /**
     * The entity itself, as the item it drops: an item frame, an armor stand.
     *
     * @property uuid ID of the entity.
     */
    public data class PlacedEntity(public val uuid: UUID) : ItemHolder

    /**
     * An item lying on the ground.
     *
     * @property uuid ID of the item entity.
     */
    public data class Dropped(public val uuid: UUID) : ItemHolder

    /**
     * A rollback holding items on their way back.
     */
    public data object Rollback : ItemHolder

    /**
     * Nowhere: the items came into being here, for [kind].
     *
     * @property kind why they appeared.
     */
    public data class Appeared(public val kind: SourceKind) : ItemHolder

    /**
     * Nowhere: the items ended here, for [kind].
     *
     * @property kind why they are gone.
     */
    public data class Gone(public val kind: SinkKind) : ItemHolder

    /**
     * A container an addon keeps: [kind] names its type, [id] the one holder,
     * as the type's codec spells it.
     *
     * Still read after the addon is gone; then nobody knows what [id] means.
     *
     * @property kind the type of container.
     * @property id the one container of that type.
     *
     * @see ItemHolderType
     */
    public data class Custom(public val kind: NamespacedName, public val id: String) : ItemHolder
}
