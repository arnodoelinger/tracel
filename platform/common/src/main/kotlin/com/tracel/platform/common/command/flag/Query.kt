package com.tracel.platform.common.command.flag

import com.tracel.api.actor.Actor
import com.tracel.api.history.EventKind
import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.RecordFilter
import com.tracel.api.history.RecordKind
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.GameServer
import com.tracel.platform.common.util.text.tr
import net.kyori.adventure.text.Component
import java.time.Instant
import java.util.*

/**
 * What the flags of a command came to once every name in them was looked up.
 */
public sealed interface Asked {
    /**
     * [center] is the block a radius was measured from, `null` if there was none.
     */
    public class Ready(
        public val query: HistoryQuery,
        public val actions: ActionFilter,
        public val center: BlockPlace?,
    ) : Asked

    public class Refused(public val reasons: List<Component>) : Asked
}

/**
 * [parsed] as a query for a lookup by [caller].
 */
public fun GameServer.lookup(caller: Caller, parsed: ParsedLookupArgs): Asked = ask(
    caller = caller,
    parsed = parsed,
    maxBlocks = ScopeLimits.MAX_BLOCK_RADIUS,
    changes = false,
    worldgen = false,
)

/**
 * [parsed] as a query for what is to be taken back, by [caller],
 * at most [maxBlocks] around them. Only who can take the world
 * back to how it was made takes [worldgen].
 */
public fun GameServer.changes(
    caller: Caller,
    parsed: ParsedLookupArgs,
    maxBlocks: Int = ScopeLimits.rollbackMaxBlocks ?: Int.MAX_VALUE,
    worldgen: Boolean = false,
): Asked = ask(
    caller = caller,
    parsed = parsed,
    maxBlocks = maxBlocks,
    changes = true,
    worldgen = worldgen,
)

/**
 * [this] as a query, its names already looked up.
 */
public fun ParsedLookupArgs.query(
    users: Collection<UUID> = emptyList(),
    notUsers: Collection<UUID> = emptyList(),
    actions: ActionFilter = ActionFilter(),
    area: LookupArea = LookupArea.Server,
    events: Set<EventKind> = emptySet(),
    natural: Boolean = this.natural,
): HistoryQuery {
    val kinds = buildSet {
        if (actions.structural && !materialOnly) {
            if (entities.isEmpty() && name == null) add(RecordKind.BLOCK)
            if (text == null) add(RecordKind.ENTITY)
        }
        if (actions.material && !structureOnly && entities.isEmpty() && text == null) add(RecordKind.ITEM)
        if (events.isNotEmpty() && entities.isEmpty() && name == null) add(RecordKind.EVENT)
    }
    val what = RecordFilter(
        kinds = kinds,
        events = if (RecordKind.EVENT in kinds) events else emptySet(),
        by = users.mapTo(HashSet()) { Actor.Player(it) },
        notBy = notUsers.mapTo(HashSet()) { Actor.Player(it) },
        causes = actions.causes,
        notCauses = actions.excludedCauses,
        blockCauses = actions.worldCauses,
        actions = actions.actions,
        notActions = actions.excludedActions,
        materials = items,
        notMaterials = notItems,
        entityTypes = entities,
        notEntityTypes = notEntities,
        text = text,
        name = name,
        natural = natural,
    )
    val query = HistoryQuery(
        area = area,
        since = since?.let(Instant::ofEpochMilli),
        until = until?.let(Instant::ofEpochMilli),
        what = what,
    )
    return narrow(query)
}

private fun GameServer.ask(
    caller: Caller,
    parsed: ParsedLookupArgs,
    maxBlocks: Int,
    changes: Boolean,
    worldgen: Boolean,
): Asked {
    if (parsed.errors.isNotEmpty()) return Asked.Refused(parsed.errors)
    val reasons = ArrayList<Component>()
    fun known(names: Set<String>): List<UUID> = names.mapNotNull { name ->
        player(name).also { if (it == null) reasons += tr("common.reason.unknown_player", "name" to name) }
    }

    val users = known(parsed.users)
    val notUsers = known(parsed.notUsers)
    val actions = Actions.parse(parsed.actions, parsed.notActions)
    reasons += actions.problems(parsed.actions + parsed.notActions)

    val plain = parsed.world?.let { world(it) }
    val region = if (plain == null) parsed.world?.let { region(it, caller) } else null
    val world = region?.world ?: plain
    if (parsed.world != null && world == null) {
        reasons += tr(if (hasRegions) "common.reason.unknown_place" else "common.reason.unknown_world", "name" to parsed.world)
    }
    if (changes && region?.exact == false) reasons += tr("common.reason.region_shape", "name" to region.id)

    val center = if (parsed.scope == null) null else parsed.anchor ?: caller.place
    if (parsed.scope != null) scopeProblem(
        scope = parsed.scope,
        center = center,
        world = world,
        worldName = world?.let { worldName(it) },
        maxBlocks = maxBlocks,
    )?.let { reasons += it }
    reasons += missingBounds(parsed)
    if (parsed.worldgen && !worldgen) reasons += tr("rollback.worldgen.only_rollback")
    if (changes && parsed.since != null && parsed.until != null && parsed.since > parsed.until) {
        reasons += tr("common.reason.no_window")
    }
    if (reasons.isNotEmpty()) return Asked.Refused(reasons)

    val events = when {
        changes -> emptySet()
        (parsed.all || parsed.text != null) && parsed.actions.isEmpty() -> EventKind.entries.toSet() - EventKind.POSITION - actions.excludedEvents
        else -> actions.events
    }
    val query = parsed.query(
        users = users,
        notUsers = notUsers,
        actions = actions,
        area = region?.area ?: areaOf(center, parsed.scope, parsed.horizontalOnly, world),
        events = events,
        natural = changes || parsed.natural,
    )
    return Asked.Ready(query, actions, center)
}
