package com.tracel.api.write

import com.tracel.api.Unstable
import com.tracel.api.actor.Actor
import com.tracel.api.item.GameItem
import com.tracel.api.result.Res
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.NamespacedName
import java.util.*

/**
 * Changing the world through `Tracel`, for a plugin granted `attribute`.
 *
 * A plain `block.type = STONE` leaves a hole in history that a later rollback cannot see;
 * these write the change and its record together, so nothing slips by.
 *
 * Example:
 * ```
 * with(attribution) {
 *     arenaFloor.forEach { it.set("minecraft:sand") }
 *     give(winner, trophy, by = Actor.Player(winner))
 * }
 * ```
 *
 * `by` is whose doing it was, the plugin's own when left out. Lookups show either with
 * the plugin as cause. A player, an entity, a block or the plugin itself can be named;
 * another plugin cannot.
 *
 * @since 1.0.x
 */
@Unstable
public interface Attribution {
    /**
     * Sets this block to [state], as `minecraft:lever[powered=true]`, and writes the change down.
     *
     * [WriteError.Unsupported] when the server knows no such block.
     */
    public suspend fun BlockPlace.set(state: String, by: Actor? = null): Res<Unit, WriteError>

    /**
     * Puts [item] into the inventory of [player] and writes down that it came
     * from the plugin.
     *
     * What did not fit is not given; the answer is how many that were.
     */
    public suspend fun give(player: UUID, item: GameItem, by: Actor? = null): Res<Int, WriteError>

    /**
     * Writes down an event of the plugin's own, found in lookups and as
     * `EventKind.CUSTOM` records.
     */
    public suspend fun record(
        name: NamespacedName,
        by: Actor? = null,
        at: BlockPlace? = null,
        text: String? = null,
    ): Res<Unit, WriteError>
}
