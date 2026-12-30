package com.tracel.platform.common.api

import com.tracel.api.actor.Actor
import com.tracel.api.history.*
import com.tracel.api.item.ItemKind
import com.tracel.api.item.SinkKind
import com.tracel.api.item.SourceKind
import com.tracel.api.result.Result
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import com.tracel.api.world.NamespacedName
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.event.ActorEvent
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.transaction.Transaction
import com.tracel.engine.model.world.*
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.entity.leashHolder
import com.tracel.platform.common.api.history.ChangeSearch
import com.tracel.platform.common.api.history.MaterialAliases
import com.tracel.platform.common.api.history.Row
import com.tracel.platform.common.server.said
import com.tracel.platform.common.server.signText
import com.tracel.platform.common.util.units.instant
import java.time.Instant
import java.util.*
import com.tracel.engine.model.cause.CauseKind as ModelCause
import com.tracel.engine.model.event.EventKind as ModelEvent
import com.tracel.engine.model.flow.FlowKind as ModelFlow
import com.tracel.engine.model.holder.SinkKind as ModelSink
import com.tracel.engine.model.holder.SourceKind as ModelSource
import com.tracel.engine.model.world.ActionKind as ModelAction

/**
 * Item name for the ledger and the block IDs it stands as, the way `MaterialAliases` answers.
 */
public typealias MaterialResolver = (String) -> Pair<String, Set<String>>

/**
 * The one place engine types turn into API types and back.
 *
 * Who and what holds items is `ActorHolders`' business, not this one's.
 */
public object ApiConversions {
    private val ANY_HEIGHT = Int.MIN_VALUE to Int.MAX_VALUE

    public fun cause(kind: ModelCause): CauseKind =
        if (kind == ModelCause.INVOLUTION) CauseKind.UNDO else CauseKind.valueOf(kind.name)

    public fun cause(kind: CauseKind): ModelCause =
        if (kind == CauseKind.UNDO) ModelCause.INVOLUTION else ModelCause.valueOf(kind.name)

    public fun action(kind: ModelAction): ActionKind = ActionKind.valueOf(kind.name)

    public fun action(kind: ActionKind): ModelAction = ModelAction.valueOf(kind.name)

    public fun event(kind: ModelEvent): EventKind = EventKind.valueOf(kind.name)

    public fun event(kind: EventKind): ModelEvent = ModelEvent.valueOf(kind.name)

    public fun source(kind: ModelSource): SourceKind = SourceKind.valueOf(kind.name)

    public fun sink(kind: ModelSink): SinkKind = SinkKind.valueOf(kind.name)

    public fun flowKind(kind: ModelFlow): FlowKind = FlowKind.valueOf(kind.name)

    public fun place(pos: BlockPos): BlockPlace = BlockPlace(pos.world.uuid, pos.x, pos.y, pos.z)

    public fun pos(place: BlockPlace): BlockPos = BlockPos(WorldId(place.world), place.x, place.y, place.z)

    public fun item(key: ItemKey): ItemKind = ItemKind(key.material, key.decoration?.hex)

    public fun kind(stored: String): NamespacedName = NamespacedName.parse(stored) ?: NamespacedName("unknown", "unknown")

    public fun region(area: LookupArea): LookupRegion? = when (area) {
        is LookupArea.Around -> {
            val r = area.radius
            val [minY, maxY] = if (area.anyHeight) ANY_HEIGHT else (area.center.y - r) to (area.center.y + r)
            box(
                area.center.world,
                area.center.x - r, minY, area.center.z - r,
                area.center.x + r, maxY, area.center.z + r,
            )
        }
        is LookupArea.Cube -> {
            val [minY, maxY] = if (area.anyHeight) ANY_HEIGHT else area.minY to area.maxY
            box(area.from.world, area.minX, minY, area.minZ, area.maxX, maxY, area.maxZ)
        }
        is LookupArea.Chunks -> {
            val x = area.center.x shr TILE_SHIFT
            val z = area.center.z shr TILE_SHIFT
            LookupRegion(
                WorldId(area.center.world),
                x - area.radius, x + area.radius, z - area.radius, z + area.radius,
            )
        }
        is LookupArea.World, LookupArea.Server -> null
    }

    public fun filter(query: HistoryQuery, materials: MaterialResolver): Result<LookupFilter, HistoryReadError> {
        val natural = Actor.Natural in query.what.by
        if (natural && query.what.by.size > 1) {
            return Result.Error(HistoryReadError.Unsupported("by(Natural) cannot be mixed with other actors."))
        }
        val holders = HashSet<HolderId>()
        for (actor in query.what.by - Actor.Natural) {
            when (val got = ActorHolders.holders(actor)) {
                is Result.Ok -> holders += got.value
                is Result.Error -> return got
            }
        }
        val excluded = HashSet<HolderId>()
        for (actor in query.what.notBy - Actor.Natural) {
            when (val got = ActorHolders.holders(actor)) {
                is Result.Ok -> excluded += got.value
                is Result.Error -> return got
            }
        }
        val causes = query.what.causes.mapTo(HashSet(), ::cause).let { named ->
            if (natural) named + (ModelCause.naturalCauses - query.what.notCauses.map(::cause).toSet()) else named
        }
        val hidden = if (query.what.natural || natural) emptySet() else ModelCause.naturalCauses - causes
        val wanted = (listOfNotNull(query.what.item?.material) + query.what.materials).map(materials)
        val without = query.what.notMaterials.map(materials)
        return Result.Ok(
            LookupFilter(
                holders = holders,
                excludedHolders = excluded,
                materials = wanted.mapTo(HashSet()) { it.first },
                blockMaterials = wanted.flatMapTo(HashSet()) { it.second },
                match = ChangeSearch.of(query.what.text, query.what.name),
                causes = causes,
                worldCauses = query.what.blockCauses?.mapTo(HashSet(), ::cause),
                excludedCauses = query.what.notCauses.mapTo(HashSet(), ::cause) + hidden,
                actions = query.what.actions.mapTo(HashSet(), ::action),
                since = query.since?.toEpochMilli(),
                until = query.until?.toEpochMilli(),
                region = region(query.area),
                world = query.area.world?.let(::WorldId),
                entity = query.what.entity,
                entityTypes = query.what.entityTypes.mapTo(HashSet(), ::entityType),
                excludedActions = query.what.notActions.mapTo(HashSet(), ::action),
                excludedMaterials = without.mapTo(HashSet()) { it.first },
                excludedBlockMaterials = without.flatMapTo(HashSet()) { it.second },
                excludedEntityTypes = query.what.notEntityTypes.mapTo(HashSet(), ::entityType),
                limit = Int.MAX_VALUE,
            ),
        )
    }

    public fun events(query: HistoryQuery): Set<ModelEvent> = when {
        RecordKind.EVENT !in query.what.kinds -> emptySet()
        query.what.events.isEmpty() -> ModelEvent.entries.toSet() - ModelEvent.POSITION
        else -> query.what.events.mapTo(HashSet(), ::event)
    }

    public fun cursor(millis: Long, seq: Long): HistoryCursor = HistoryCursor(millis, seq)

    internal fun records(row: Row, query: HistoryQuery, items: Set<String>, rolled: Map<Long, Long>): List<HistoryRecord> =
        when (row) {
            is Row.World -> listOfNotNull(record(row.change, query, rolled[row.change.seq.raw]))
            is Row.Txn -> records(row.transaction, query, items, rolled)
            is Row.Event -> listOf(record(row.event))
        }

    public fun record(change: WorldChange, query: HistoryQuery, rolledAt: Long?): HistoryRecord? {
        val at = Instant.ofEpochMilli(change.epochMillis)
        val actor = ActorHolders.actor(change.causedBy, change.cause)
        val cursor = cursor(change.epochMillis, change.seq.raw)
        val rolledBack = instant(rolledAt)
        return when (val subject = change.subject) {
            is ChangeSubject.Block -> if (RecordKind.BLOCK !in query.what.kinds) null else BlockRecord(
                at, actor, cause(change.cause), rolledBack, place(change.at), cursor,
                action(change.action), subject.before.data.value, subject.after.data.value,
                signText(change.action, subject.before), signText(change.action, subject.after),
            )
            is ChangeSubject.Entity -> if (RecordKind.ENTITY !in query.what.kinds) null else EntityRecord(
                at, actor, cause(change.cause), rolledBack, place(change.at), cursor,
                action(change.action), subject.entity, subject.type.value,
                existedBefore = subject.before != null, existsAfter = subject.after != null,
                leashedBefore = subject.before?.extras.leashHolder != null,
                leashedAfter = subject.after?.extras.leashHolder != null,
            )
        }
    }

    public fun records(transaction: Transaction, query: HistoryQuery, items: Set<String>, rolled: Map<Long, Long>): List<ItemFlow> {
        val at = Instant.ofEpochMilli(transaction.epochMillis)
        val actor = ActorHolders.actor(transaction.causedBy, transaction.cause)
        val cursor = cursor(transaction.epochMillis, transaction.seq.raw)
        val rolledBack = instant(rolled[transaction.seq.raw])
        val place = transaction.at?.let(::place)
        val wanted = query.what.item
        return transaction.flows.mapNotNull { (val itemKey, val quantity, val source, val destination, val kind1 = kind) ->
            val kind = item(itemKey)
            if (items.isNotEmpty() && items.none { kind.material.equals(it, ignoreCase = true) }) return@mapNotNull null
            if (wanted != null && query.what.exactItem && kind.variant != wanted.variant) return@mapNotNull null
            ItemFlow(
                at, actor, cause(transaction.cause), rolledBack, place, cursor,
                kind, quantity.raw, ActorHolders.holder(source), ActorHolders.holder(destination), flowKind(kind1),
            )
        }
    }

    public fun record(event: ActorEvent): EventRecord {
        val actor = ActorHolders.actor(event.by, ModelCause.PLAYER_ACTION)
        val cause = when (actor) {
            is Actor.Player -> CauseKind.PLAYER_ACTION
            is Actor.Plugin -> CauseKind.PLUGIN
            else -> CauseKind.UNKNOWN
        }
        val custom = event.kind == ModelEvent.CUSTOM
        val raw = event.text
        val name = if (custom) raw?.substringBefore(' ')?.let(NamespacedName::parse) else null
        val text = if (custom) raw?.substringAfter(' ', "")?.ifEmpty { null } else raw
        return EventRecord(
            Instant.ofEpochMilli(event.epochMillis), actor, cause, null, event.at?.let(::place),
            cursor(event.epochMillis, event.seq.raw), event(event.kind), text, event.entity, name,
        )
    }

    public fun customText(name: NamespacedName, text: String?): String = if (text.isNullOrEmpty()) "$name" else "$name $text"

    private fun entityType(name: String): String =
        if (':' in name) name.lowercase() else "minecraft:${name.lowercase()}"

    private fun signText(action: ModelAction, shape: BlockShape): String? =
        if (action == ModelAction.SIGN_EDIT) shape.said else null

    private fun box(world: UUID, minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) =
        LookupRegion(
            WorldId(world),
            minX shr TILE_SHIFT, maxX shr TILE_SHIFT, minZ shr TILE_SHIFT, maxZ shr TILE_SHIFT,
            Box(minX, maxX, minY, maxY, minZ, maxZ),
        )
}
