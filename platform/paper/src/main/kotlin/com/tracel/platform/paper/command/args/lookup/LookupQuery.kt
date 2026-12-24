package com.tracel.platform.paper.command.args.lookup

import com.tracel.api.actor.Actor
import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.RecordKind
import com.tracel.api.history.What
import com.tracel.api.world.LookupArea
import com.tracel.engine.model.event.EventKind
import com.tracel.platform.paper.api.read.ApiConversions
import com.tracel.platform.paper.command.args.action.ActionFilter
import java.time.Instant
import java.util.UUID

/**
 * What a lookup command line reads, as the API asks for it: the blocks and entities,
 * the items, and the [events] it shows, each half only when the line wants it.
 */
internal fun ParsedLookupArgs.lookupQuery(
    users: Collection<UUID>,
    actions: ActionFilter,
    area: LookupArea,
    events: Set<EventKind> = emptySet(),
    notUsers: Collection<UUID> = emptyList(),
): HistoryQuery = query(users, notUsers, actions, area, natural, events)

/**
 * What a rollback command line takes back.
 *
 * A rollback never hides the world's own doings: if fire burned it, it comes back.
 */
internal fun ParsedLookupArgs.rollbackQuery(
    users: Collection<UUID>,
    actions: ActionFilter,
    area: LookupArea,
    notUsers: Collection<UUID> = emptyList(),
): HistoryQuery = query(users, notUsers, actions, area, natural = true, events = emptySet())

private fun ParsedLookupArgs.query(
    users: Collection<UUID>,
    notUsers: Collection<UUID>,
    actions: ActionFilter,
    area: LookupArea,
    natural: Boolean,
    events: Set<EventKind>,
): HistoryQuery {
    val kinds = buildSet {
        if (actions.structural && !materialOnly) {
            if (entities.isEmpty() && name == null) add(RecordKind.BLOCK)
            if (text == null) add(RecordKind.ENTITY)
        }
        if (actions.material && !structureOnly && entities.isEmpty() && text == null) add(RecordKind.ITEM)
        if (events.isNotEmpty() && entities.isEmpty() && name == null) add(RecordKind.EVENT)
    }
    val what = What(
        kinds = kinds,
        events = if (RecordKind.EVENT in kinds) events.mapTo(HashSet(), ApiConversions::event) else emptySet(),
        by = users.mapTo(HashSet()) { Actor.Player(it) },
        causes = actions.causes.mapTo(HashSet(), ApiConversions::cause),
        blockCauses = actions.worldCauses.mapTo(HashSet(), ApiConversions::cause),
        actions = actions.actions.mapTo(HashSet(), ApiConversions::action),
        materials = items,
        text = text,
        name = name,
        natural = natural,
        entityTypes = entities,
        notBy = notUsers.mapTo(HashSet()) { Actor.Player(it) },
        notCauses = actions.excludedCauses.mapTo(HashSet(), ApiConversions::cause),
        notActions = actions.excludedActions.mapTo(HashSet(), ApiConversions::action),
        notMaterials = notItems,
        notEntityTypes = notEntities,
    )
    val query = HistoryQuery(
        area = area,
        since = since?.let(Instant::ofEpochMilli),
        until = until?.let(Instant::ofEpochMilli),
        what = what,
    )
    return withParts(query)
}
