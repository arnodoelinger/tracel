package com.tracel.storage.chrono

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.model.holder.HolderId
import com.tracel.model.world.Box
import com.tracel.model.world.LookupRegion
import com.tracel.storage.Interning
import com.tracel.storage.StorageUnit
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
) {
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
    fun found(reader: ChronoReader, lane: Lane, merged: Boolean = true, pieces: Boolean = false): List<Found>? {
        if (lane == Lane.ENTITIES && !entities) return null
        if (lane == Lane.BLOCKS && entity != null) return null
        val found = when {
            tiles != null -> reader.select(tiles, sieve, lane, whole = !pieces)
            actors != null -> actors.flatMap { a -> reader.selectAnywhere(a, sieve.onlyBy(a), lane) }
            else -> reader.selectAnywhere(null, sieve, lane)
        }.filter { world == null || it.tile.world == world }.let { byEntity(it) }
        return if (merged && !pieces) mergeTiles(found) else found
    }

    /**
     * The same question as a walk, newest first, from below ([belowMillis], [belowSeq]).
     */
    fun walk(chrono: Chrono, belowMillis: Long, belowSeq: Long): NewestWalk {
        val lanes = Lane.WORLD.filter { lane ->
            !(lane == Lane.ENTITIES && !entities) && !(lane == Lane.BLOCKS && entity != null)
        }
        val wanted = entity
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
            keep = if (wanted == null) null else { _, rows, r ->
                rows.uuidHigh?.get(r) == wanted.mostSignificantBits && rows.uuidLow?.get(r) == wanted.leastSignificantBits
            },
            belowMillis = belowMillis,
            belowSeq = belowSeq,
        )
    }

    private fun byEntity(found: List<Found>): List<Found> {
        val wanted = entity ?: return found
        return found.mapNotNull { f ->
            val high = f.rows.uuidHigh ?: return@mapNotNull null
            val low = f.rows.uuidLow ?: return@mapNotNull null
            val keep = IntArray(f.rows.size)
            var n = 0
            for (r in 0 until f.rows.size) {
                keep[n] = r
                n += if (high[r] == wanted.mostSignificantBits && low[r] == wanted.leastSignificantBits) 1 else 0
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
                        (filter.actions.isEmpty() || ChronoKinds.action(kind) in filter.actions)
            }
            var actors = if (holders.isNotEmpty()) IdTest.of(holders) else IdTest.ANY
            if (excluded.isNotEmpty()) actors = actors and IdTest.none(excluded)
            val material = filter.material
            val states = if (material == null) null else {
                val memo = HashMap<Int, Boolean>()
                IdTest { id ->
                    synchronized(memo) {
                        memo.getOrPut(id) {
                            WorldFilter.matches(
                                interning.resolveBlockData(unit, id).value,
                                material,
                                filter.blockMaterials
                            )
                        }
                    }
                }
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
                entities = material == null,
                entity = filter.entity,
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
