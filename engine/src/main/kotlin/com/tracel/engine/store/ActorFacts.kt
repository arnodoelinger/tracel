package com.tracel.engine.store

import com.tracel.engine.model.actor.ModeTimeline
import com.tracel.engine.model.actor.VisitTimeline
import com.tracel.engine.model.world.entity.EntityTypeKey
import java.util.*

/**
 * What the log cannot say about who did a thing: a mob's type and a player's game mode.
 *
 * A mob's type is written once, when the mob first gets an ID. A player's mode is a timeline,
 * one row per switch.
 */
public interface ActorFacts {
    /**
     * Notes that [player] was in [mode] from [millis] on, unless that is the mode they
     * were already in.
     */
    public suspend fun noteMode(player: UUID, mode: Int, millis: Long)

    /**
     * Notes that [player] opened a container at [millis]; the visit stays
     * open until [closeVisit].
     */
    public suspend fun openVisit(player: UUID, millis: Long)

    /**
     * Notes that [player] let go of the container they had open, if they had one.
     */
    public suspend fun closeVisit(player: UUID, millis: Long)

    /**
     * The container visits of each of [players]; a player with none is left out.
     */
    public suspend fun visitsOf(players: Collection<UUID>): Map<UUID, VisitTimeline>

    /**
     * The mode of each of [players] over time; a player with no rows is left out.
     */
    public suspend fun modesOf(players: Collection<UUID>): Map<UUID, ModeTimeline>

    /**
     * The type of each of [entities] that was written down; the rest are left out.
     */
    public suspend fun kindsOf(entities: Collection<UUID>): Map<UUID, EntityTypeKey>
}
