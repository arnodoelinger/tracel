package com.tracel.platform.paper.api.read

import com.tracel.api.actor.Actor
import com.tracel.api.history.*
import com.tracel.api.history.ActionKind
import com.tracel.api.item.ItemKind
import com.tracel.api.item.SinkKind
import com.tracel.api.item.SourceKind
import com.tracel.api.result.Res
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import com.tracel.api.world.NamespacedName
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.model.event.ActorEvent
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.transaction.Transaction
import com.tracel.model.world.*
import com.tracel.model.world.block.BlockShape
import com.tracel.model.world.entity.leashHolder
import com.tracel.platform.paper.cartridges.cargo.SignText
import java.time.Instant
import java.util.*
import com.tracel.model.cause.CauseKind as ModelCause
import com.tracel.model.event.EventKind as ModelEvent
import com.tracel.model.flow.FlowKind as ModelFlow
import com.tracel.model.holder.SinkKind as ModelSink
import com.tracel.model.holder.SourceKind as ModelSource
import com.tracel.model.world.ActionKind as ModelAction

/**
 * Item name for the ledger and the block IDs it stands as, the way `MaterialAliases` answers.
 */
internal typealias MaterialResolver = (String) -> Pair<String, Set<String>>

/**
 * The one place engine types turn into API types and back.
 *
 * Who and what holds items is `ActorHolders`' business, not this one's.
 */
internal object ApiConversions {
    private val ANY_HEIGHT = Int.MIN_VALUE to Int.MAX_VALUE

    fun cause(kind: ModelCause): CauseKind = CauseKind.valueOf(kind.name)

    fun cause(kind: CauseKind): ModelCause = ModelCause.valueOf(kind.name)

    fun action(kind: ModelAction): ActionKind = ActionKind.valueOf(kind.name)

    fun action(kind: ActionKind): ModelAction = ModelAction.valueOf(kind.name)

    fun event(kind: ModelEvent): EventKind = EventKind.valueOf(kind.name)

    fun event(kind: EventKind): ModelEvent = ModelEvent.valueOf(kind.name)

    fun source(kind: ModelSource): SourceKind = SourceKind.valueOf(kind.name)

    fun sink(kind: ModelSink): SinkKind = SinkKind.valueOf(kind.name)

    fun flowKind(kind: ModelFlow): FlowKind = FlowKind.valueOf(kind.name)

    fun place(pos: BlockPos): BlockPlace = BlockPlace(pos.world.uuid, pos.x, pos.y, pos.z)

    fun pos(place: BlockPlace): BlockPos = BlockPos(WorldId(place.world), place.x, place.y, place.z)

    fun item(key: ItemKey): ItemKind = ItemKind(key.material, key.decoration?.hex)

    fun kind(stored: String): NamespacedName = NamespacedName.parse(stored) ?: NamespacedName("unknown", "unknown")

    fun region(area: LookupArea): LookupRegion? = when (area) {
        is LookupArea.Around -> {
            val r = area.radius
            val [minY, maxY] = if (area.anyHeight) ANY_HEIGHT else (area.center.y - r) to (area.center.y + r)
            box(
                area.world,
                area.center.x - r, minY, area.center.z - r,
                area.center.x + r, maxY, area.center.z + r,
            )
        }
        is LookupArea.Cube -> {
            val [minY, maxY] = if (area.anyHeight) ANY_HEIGHT else area.minY to area.maxY
            box(area.world, area.minX, minY, area.minZ, area.maxX, maxY, area.maxZ)
        }
        is LookupArea.Chunks -> {
            val x = area.center.x shr TILE_SHIFT
            val z = area.center.z shr TILE_SHIFT
            LookupRegion(
                WorldId(area.world),
                x - area.radius, x + area.radius, z - area.radius, z + area.radius,
            )
        }
        is LookupArea.World -> null
    }

    fun filter(query: HistoryQuery, materials: MaterialResolver): Res<LookupFilter, HistoryReadError> {
        val natural = Actor.Natural in query.by
        if (natural && query.by.size > 1) {
            return Res.Err(HistoryReadError.Unsupported("by(Natural) cannot be mixed with other actors."))
        }
        val holders = HashSet<HolderId>()
        for (actor in query.by - Actor.Natural) {
            when (val got = ActorHolders.holders(actor)) {
                is Res.Ok -> holders += got.value
                is Res.Err -> return got
            }
        }
        val excluded = HashSet<HolderId>()
        for (actor in query.notBy - Actor.Natural) {
            when (val got = ActorHolders.holders(actor)) {
                is Res.Ok -> excluded += got.value
                is Res.Err -> return got
            }
        }
        val causes = query.causes.mapTo(HashSet(), ::cause).let { named ->
            if (natural) named + (ModelCause.naturalCauses - query.notCauses.map(::cause).toSet()) else named
        }
        val hidden = if (query.natural || natural) emptySet() else ModelCause.naturalCauses - causes
        val wanted = (listOfNotNull(query.item?.material) + query.materials).map(materials)
        val without = query.notMaterials.map(materials)
        val area = query.area
        return Res.Ok(
            LookupFilter(
                holders = holders,
                excludedHolders = excluded,
                materials = wanted.mapTo(HashSet()) { it.first },
                blockMaterials = wanted.flatMapTo(HashSet()) { it.second },
                match = ChangeSearch.of(query.text, query.name),
                causes = causes,
                worldCauses = query.blockCauses?.mapTo(HashSet(), ::cause),
                excludedCauses = query.notCauses.mapTo(HashSet(), ::cause) + hidden,
                actions = query.actions.mapTo(HashSet(), ::action),
                since = query.since?.toEpochMilli(),
                until = query.until?.toEpochMilli(),
                region = area?.let(::region),
                world = area?.let { WorldId(it.world) },
                entity = query.entity,
                entityTypes = query.entityTypes.mapTo(HashSet(), ::entityType),
                excludedActions = query.notActions.mapTo(HashSet(), ::action),
                excludedMaterials = without.mapTo(HashSet()) { it.first },
                excludedBlockMaterials = without.flatMapTo(HashSet()) { it.second },
                excludedEntityTypes = query.notEntityTypes.mapTo(HashSet(), ::entityType),
                limit = Int.MAX_VALUE,
            ),
        )
    }

    private fun entityType(name: String): String =
        if (':' in name) name.lowercase() else "minecraft:${name.lowercase()}"

    fun rollbackFilter(query: HistoryQuery, materials: MaterialResolver): Res<LookupFilter, HistoryReadError> =
        filter(query.copy(natural = true), materials)

    fun events(query: HistoryQuery): Set<ModelEvent> = when {
        RecordKind.EVENT !in query.kinds -> emptySet()
        query.events.isEmpty() -> ModelEvent.entries.toSet()
        else -> query.events.mapTo(HashSet(), ::event)
    }

    fun cursor(millis: Long, seq: Long): HistoryCursor = HistoryCursor(millis, seq)

    fun record(change: WorldChange, query: HistoryQuery, rolled: Map<Long, Long>): HistoryRecord? =
        record(change, query, rolled[change.seq.raw])

    fun record(change: WorldChange, query: HistoryQuery, rolledAt: Long?): HistoryRecord? {
        val at = Instant.ofEpochMilli(change.epochMillis)
        val actor = ActorHolders.actor(change.causedBy, change.cause)
        val cursor = cursor(change.epochMillis, change.seq.raw)
        val rolledBack = instant(rolledAt)
        return when (val subject = change.subject) {
            is ChangeSubject.Block -> if (RecordKind.BLOCK !in query.kinds) null else BlockRecord(
                at, actor, cause(change.cause), rolledBack, place(change.at), cursor,
                action(change.action), subject.before.data.value, subject.after.data.value,
                signText(change.action, subject.before), signText(change.action, subject.after),
            )
            is ChangeSubject.Entity -> if (RecordKind.ENTITY !in query.kinds) null else EntityRecord(
                at, actor, cause(change.cause), rolledBack, place(change.at), cursor,
                action(change.action), subject.entity, subject.type.value,
                existedBefore = subject.before != null, existsAfter = subject.after != null,
                leashedBefore = subject.before?.extras.leashHolder != null,
                leashedAfter = subject.after?.extras.leashHolder != null,
            )
        }
    }

    fun records(transaction: Transaction, query: HistoryQuery, items: Set<String>, rolled: Map<Long, Long>): List<ItemFlow> {
        val at = Instant.ofEpochMilli(transaction.epochMillis)
        val actor = ActorHolders.actor(transaction.causedBy, transaction.cause)
        val cursor = cursor(transaction.epochMillis, transaction.seq.raw)
        val rolledBack = instant(rolled[transaction.seq.raw])
        val place = transaction.at?.let(::place)
        val wanted = query.item
        return transaction.flows.mapNotNull { (val itemKey, val quantity, val source, val destination, val kind1 = kind) ->
            val kind = item(itemKey)
            if (items.isNotEmpty() && items.none { kind.material.equals(it, ignoreCase = true) }) return@mapNotNull null
            if (wanted != null && query.exactItem && kind.variant != wanted.variant) return@mapNotNull null
            ItemFlow(
                at, actor, cause(transaction.cause), rolledBack, place, cursor,
                kind, quantity.raw, ActorHolders.holder(source), ActorHolders.holder(destination), flowKind(kind1),
            )
        }
    }

    fun record(event: ActorEvent): EventRecord {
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

    fun customText(name: NamespacedName, text: String?): String = if (text.isNullOrEmpty()) "$name" else "$name $text"

    private fun signText(action: ModelAction, shape: BlockShape): String? =
        if (action == ModelAction.SIGN_EDIT) SignText.of(shape) else null

    private fun box(world: UUID, minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) =
        LookupRegion(
            WorldId(world),
            minX shr TILE_SHIFT, maxX shr TILE_SHIFT, minZ shr TILE_SHIFT, maxZ shr TILE_SHIFT,
            Box(minX, maxX, minY, maxY, minZ, maxZ),
        )

    private fun instant(millis: Long?): Instant? = millis?.let(Instant::ofEpochMilli)
}
