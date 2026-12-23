package com.tracel.storage.chrono

import com.tracel.model.world.ChangeSubject
import com.tracel.engine.log.lookup.ChangeMatch
import it.unimi.dsi.fastutil.ints.IntSet
import it.unimi.dsi.fastutil.ints.IntOpenHashSet
import com.tracel.model.world.entity.EntityTypeKey
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.model.holder.HolderId
import com.tracel.model.world.Box
import com.tracel.model.world.LookupRegion
import com.tracel.storage.Interning
import com.tracel.storage.StorageUnit
import com.tracel.storage.chrono.capsule.Capsule
import com.tracel.storage.chrono.capsule.CapsuleView
import com.tracel.storage.chrono.query.*
import com.tracel.storage.history.WorldFilter
import com.tracel.storage.history.idsFor
import java.util.*

/**
 * A [LookupFilter] in chrono's terms: the sieve, and where to look — the tiles of a region,
 * the capsules of some actors, or everything newest first.
 *
 * Rollback bookkeeping is never lookup history. A material names blocks, so a filter with one
 * leaves entities out.
 */
internal class LookupPlan private constructor(
    private val sieve: Sieve,
    private val tiles: List<Tile>?,
    private val actors: List<Int>?,
    private val world: Int?,
    private val entities: Boolean,
    private val entity: UUID?,
    private val types: IntSet?,
    private val banned: IdTest?,
    private val bannedTypes: IntSet?,
    private val match: ChangeMatch?,
    private val changes: Changes,
) {
    private val oneEntity: Boolean get() = entity != null || types != null
    private val picky: Boolean get() = oneEntity || banned != null || bannedTypes != null || match != null

    val since: Long get() = sieve.since
    val anywhere: Boolean get() = !oneEntity && tiles == null && actors == null

    fun admits(tile: Tile): Boolean = world == null || tile.world == world

    fun run(reader: ChronoReader, ends: Boolean, dropped: Dropped? = null, only: Lane? = null): List<Pair<Lane, Found>> {
        val out = ArrayList<Pair<Lane, Found>>()
        for (lane in Lane.WORLD) {
            if (only != null && lane != only) continue
            val found = found(reader, lane, merged = ends) ?: continue
            val kept = if (ends) reader.endsOf(found, lane, dropped) else found
            for (f in kept) out += lane to f
        }
        return out
    }

    /**
     * What [lane] holds for this plan, in ascending sequence, one [Found] per tile when [merged].
     */
    fun found(reader: ChronoReader, lane: Lane, merged: Boolean = true): List<Found>? {
        if (lane == Lane.ENTITIES && !entities) return null
        if (lane == Lane.BLOCKS && oneEntity) return null
        val found = when {
            tiles != null -> reader.select(tiles, sieve, lane)
            actors != null -> actors.flatMap { a -> reader.selectAnywhere(a, sieve.onlyBy(a), lane) }
            else -> reader.selectAnywhere(null, sieve, lane)
        }.filter { world == null || it.tile.world == world }.let { narrowed(it) }
        return if (merged) mergeTiles(found) else found
    }

    /**
     * Every tile that may hold a block change this plan picks.
     */
    fun tiles(reader: ChronoReader): Collection<Tile> {
        val all = when {
            oneEntity -> emptyList()
            tiles != null -> tiles
            actors != null -> actors.flatMapTo(HashSet()) { a -> reader.gather.walk(a, Lane.BLOCKS, since).map { it.first } }
            else -> reader.gather.walk(null, Lane.BLOCKS, since).mapTo(HashSet()) { it.first }
        }
        return if (world == null) all else all.filter { it.world == world }
    }

    /**
     * Whether [capsule] may hold a block change this plan picks, by its header alone.
     */
    fun reaches(capsule: CapsuleView): Boolean =
        capsule.maxMillis >= since && capsule.minMillis <= sieve.until &&
                capsule.actors.any(sieve.actors::admits) && capsule.kinds.any(sieve.kinds::admits) &&
                (sieve.states == null || capsule !is Capsule || capsule.states.any(sieve.states::admits))

    /**
     * Whether this plan picks the block change of [tile] in these columns.
     */
    fun picks(
        tile: Tile, millis: Long, cell: Int, actor: Int, kind: Int,
        before: Int, after: Int, beforeExtras: ByteArray?, afterExtras: ByteArray?,
    ): Boolean =
        sieve.admitsTime(millis) && sieve.actors.admits(actor) && sieve.kinds.admits(kind) &&
                sieve.box.contains(tile, Cell(cell)) &&
                (sieve.states == null || sieve.states.admits(before) || sieve.states.admits(after)) &&
                admitsBlock(before, after, beforeExtras, afterExtras)

    /**
     * The same question as a walk, newest first, from below ([belowMillis], [belowSeq]).
     */
    fun walk(chrono: Chrono, belowMillis: Long, belowSeq: Long): NewestWalk {
        val lanes = Lane.WORLD.filter { lane ->
            !(lane == Lane.ENTITIES && !entities) && !(lane == Lane.BLOCKS && oneEntity)
        }
        return NewestWalk(
            spots = { unit, fresh, below ->
                chrono.listings.list(SpotsKey(lanes, tiles, actors, world), unit, below, fresh) {
                    val source = chrono.capsules(unit)
                    val out = ArrayList<Spot>()
                    for (lane in lanes) when {
                        tiles != null -> for (tile in tiles) source.spots(tile, lane, out)
                        actors != null -> for (actor in actors) source.spots(lane, actor, out)
                        else -> source.spots(lane, null, out)
                    }
                    if (world == null) out else out.filter { it.tile.world == world }
                }
            },
            sieve = sieve,
            keep = if (!picky) null else { tile, rows, r -> admits(tile, rows, r) },
            belowMillis = belowMillis,
            belowSeq = belowSeq,
        )
    }

    private fun admits(tile: Tile, rows: Rows, r: Int): Boolean {
        val high = rows.uuidHigh
            ?: return !oneEntity && admitsBlock(rows.before[r], rows.after[r], rows.beforeExtrasAt(r), rows.afterExtrasAt(r))
        val type = rows.after[r]
        return (entity == null || high[r] == entity.mostSignificantBits && rows.uuidLow?.get(r) == entity.leastSignificantBits) &&
                (types == null || types.contains(type)) && (bannedTypes == null || !bannedTypes.contains(type)) &&
                (match == null || matches(match, tile, rows, r))
    }

    private fun admitsBlock(before: Int, after: Int, beforeExtras: ByteArray?, afterExtras: ByteArray?): Boolean {
        if (banned != null && (banned.admits(before) || banned.admits(after))) return false
        if (match == null) return true
        if (beforeExtras == null && afterExtras == null) return false
        val [was, became] = synchronized(changes) { changes.shape(before, beforeExtras) to changes.shape(after, afterExtras) }
        return match.block(was) || match.block(became)
    }

    private fun matches(wanted: ChangeMatch, tile: Tile, rows: Rows, r: Int): Boolean {
        if (rows.beforeExtrasAt(r) == null && rows.afterExtrasAt(r) == null) return false
        val subject = synchronized(changes) { changes.change(Lane.ENTITIES, tile, rows, r) }.subject as ChangeSubject.Entity
        return subject.before?.let(wanted::entity) == true || subject.after?.let(wanted::entity) == true
    }

    private fun narrowed(found: List<Found>): List<Found> {
        if (!picky) return found
        return found.mapNotNull { f ->
            val keep = IntArray(f.rows.size)
            var n = 0
            for (r in 0 until f.rows.size) {
                keep[n] = r
                n += if (admits(f.tile, f.rows, r)) 1 else 0
            }
            if (n == 0) null else Found(f.tile, f.rows.pick(keep, n))
        }
    }

    private fun mergeTiles(found: List<Found>): List<Found> {
        if (found.size < 2) return found
        return found.groupBy { it.tile.packed }.map { [packed, parts] ->
            if (parts.size == 1) parts[0] else Found(Tile(packed), Rows.concat(parts.map { it.rows }).sorted())
        }
    }

    companion {
        fun of(unit: StorageUnit, interning: Interning, filter: LookupFilter): LookupPlan? {
            (val holders, val excluded, val world, val matchesNothing) = interning.idsFor(unit, filter)
            if (matchesNothing) return null
            val causes = filter.worldCauses ?: filter.causes
            val kinds = IdTest { kind ->
                val cause = ChronoKinds.cause(kind)
                !cause.isBookkeeping &&
                        filter.admitsCause(cause, causes) &&
                        (filter.actions.isEmpty() || ChronoKinds.action(kind) in filter.actions) &&
                        ChronoKinds.action(kind) !in filter.excludedActions
            }
            var actors = if (holders.isNotEmpty()) IdTest.of(holders) else IdTest.ANY
            if (excluded.isNotEmpty()) actors = actors and IdTest.none(excluded)
            val materials = filter.materials
            val states = if (materials.isEmpty()) null else {
                val memo = HashMap<Int, Boolean>()
                IdTest { id ->
                    synchronized(memo) {
                        memo.getOrPut(id) {
                            val data = interning.resolveBlockData(unit, id).value
                            materials.any { WorldFilter.matches(data, it, filter.blockMaterials) }
                        }
                    }
                }
            }
            val types = if (filter.entityTypes.isEmpty()) null else IntOpenHashSet().apply {
                for (type in filter.entityTypes) interning.findEntityTypeId(unit, EntityTypeKey(type))?.let { add(it) }
                if (isEmpty()) return null
            }
            val excludedNames = filter.excludedMaterials
            val banned = if (excludedNames.isEmpty()) null else {
                val memo = HashMap<Int, Boolean>()
                IdTest { id ->
                    synchronized(memo) {
                        memo.getOrPut(id) {
                            val data = interning.resolveBlockData(unit, id).value
                            excludedNames.any { WorldFilter.matches(data, it, filter.excludedBlockMaterials) }
                        }
                    }
                }
            }
            val bannedTypes = if (filter.excludedEntityTypes.isEmpty()) null else IntOpenHashSet().apply {
                for (type in filter.excludedEntityTypes) interning.findEntityTypeId(unit, EntityTypeKey(type))?.let { add(it) }
            }
            val region = filter.region
            val place = region?.let { placeOf(unit, interning, it) ?: return null }
            val sieve = Sieve(
                since = filter.since ?: Long.MIN_VALUE,
                until = filter.until ?: Long.MAX_VALUE,
                actors = actors,
                kinds = kinds,
                states = states,
                box = place?.second ?: Box.box,
            )
            return LookupPlan(
                sieve,
                tiles = place?.first,
                actors = if (place == null && holders.isNotEmpty() && filter.holders.all { it is HolderId.Player }) holders.toList() else null,
                world = world,
                entities = materials.isEmpty(),
                entity = filter.entity,
                types = types,
                banned = banned,
                bannedTypes = bannedTypes,
                match = filter.match,
                changes = Changes(interning, unit),
            )
        }

        fun placeOf(unit: StorageUnit, interning: Interning, region: LookupRegion): Pair<List<Tile>, Box>? {
            val world = interning.findWorldId(unit, region.world) ?: return null
            val tiles = ArrayList<Tile>()
            for (x in region.minTileX..region.maxTileX) for (z in region.minTileZ..region.maxTileZ) tiles += Tile.of(
                world,
                x,
                z
            )
            return tiles to region.box
        }
    }
}

private data class SpotsKey(val lanes: List<Lane>, val tiles: List<Tile>?, val actors: List<Int>?, val world: Int?)
