package com.tracel.api.history

import com.tracel.api.actor.PlayerMode
import com.tracel.api.world.NamespacedName
import java.time.Instant
import java.util.*

/**
 * What history knows about the players and mobs in the records it has been shown.
 *
 * Starts empty.
 *
 * @since 1.0.x
 */
public interface ActorFacts {
    /**
     * Reads what is not known yet about the players and mobs among the actors
     * and holders of [records].
     *
     * Call it before asking for anything: the rest answers only from what was learned.
     *
     * @param records what was read, in any order.
     */
    public suspend fun learn(records: Collection<HistoryRecord>)

    /**
     * The type of mob [uuid], if history knows it.
     *
     * @param uuid ID of the entity.
     *
     * @return its type, as e.g., `minecraft:zombie`, or `null`.
     */
    public fun entityType(uuid: UUID): NamespacedName?

    /**
     * The mode [player] was in at [at], if history knows it.
     *
     * @param player ID of the player.
     * @param at the moment to ask about.
     *
     * @return the game mode, or `null`
     */
    public fun mode(player: UUID, at: Instant): PlayerMode?

    /**
     * When the container visit [player] was in at [at] began, if they were in one.
     *
     * @param player ID of the player.
     * @param at the moment to ask about.
     *
     * @return when the visit began, or `null`.
     */
    public fun visitStart(player: UUID, at: Instant): Instant?
}
