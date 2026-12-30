package com.tracel.api.write

import com.tracel.api.actor.Actor
import com.tracel.api.addon.EventTypes
import com.tracel.api.item.GameItem
import com.tracel.api.result.Result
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
public interface Attribution {
    /**
     * Sets this block to [state], as `minecraft:lever[powered=true]`, and writes the change down.
     *
     * Fails with:
     * - [WriteError.Unsupported] when the server knows no such block, or [by] cannot be named;
     * - [WriteError.Unloaded] when the world is not loaded;
     * - [WriteError.Revoked] when the connection is closed;
     * - [WriteError.Failed] when the write broke.
     *
     * The block is updated as if a player had set it, so its neighbors react.
     *
     * @param state the block data to set.
     * @param by whose doing it is; the plugin's own when `null`.
     */
    public suspend fun BlockPlace.set(state: String, by: Actor? = null): Result<Unit, WriteError>

    /**
     * Puts [item] into the inventory of [player] and writes down that it came
     * from the plugin.
     *
     * Warning: [Result.Ok] does not mean all of it was given. What did not fit is not given;
     * the answer is how many that were.
     *
     * Only the main inventory is filled, never the armor slots or the other hand.
     *
     * Fails with:
     * - [WriteError.Offline] when the player is not online;
     * - [WriteError.Unsupported] when [by] cannot be named;
     * - [WriteError.Revoked] when the connection is closed;
     * - [WriteError.Failed] when the write broke.
     *
     * @param player who gets it.
     * @param item the stack to give, its count included.
     * @param by whose doing it is; the plugin's own when `null`.
     *
     * @return how many did not fit, `0` when all did.
     */
    public suspend fun give(player: UUID, item: GameItem, by: Actor? = null): Result<Int, WriteError>

    /**
     * Writes down an event of the plugin's own, found in lookups and as
     * `EventKind.CUSTOM` records.
     *
     * Fails with:
     * - [WriteError.Unsupported] when [by] cannot be named;
     * - [WriteError.Revoked] when the connection is closed;
     * - [WriteError.Failed] when the write broke.
     *
     * @param name what kind of event it is, in the plugin's own namespace.
     * @param by who did it; the plugin itself when `null`.
     * @param at where it happened, or `null` for nowhere in particular.
     * @param text what to say about it, or `null` for the name alone.
     *
     * @see EventTypes
     */
    public suspend fun record(
        name: NamespacedName,
        by: Actor? = null,
        at: BlockPlace? = null,
        text: String? = null,
    ): Result<Unit, WriteError>
}
