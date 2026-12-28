package com.tracel.platform.common.rollback.items

import com.tracel.platform.common.server.game
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.blockPos
import com.tracel.engine.model.holder.entityUuid
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.EntityCensus
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.engine.rollback.material.deltas.Deltas
import com.tracel.platform.common.capture.items.Experience
import com.tracel.platform.common.rollback.block.blockAt
import com.tracel.platform.common.rollback.world.LiveWorld
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Finds the entities a restore moves things of.
 */
internal class Census(private val restorer: MaterialRestorer) {
    private val server = restorer.server

    suspend fun vanished(holders: Set<HolderId>): Set<HolderId> {
        val piles = holders.filterIsInstance<HolderId.ItemEntity>()
        if (piles.isEmpty()) return emptySet()
        return confirmGone(withContext(restorer.schedulers.global) { piles.filterTo(HashSet()) { !it.lies } })
    }

    /**
     * The global thread's word for "gone" is not enough: `Folia` often answers `null`
     * for an entity two regions away, and a pile marked vanished is compensated while
     * it still lies there.
     *
     * Ask again where it was last seen, with its chunk and entities loaded.
     */
    suspend fun confirmGone(suspects: Set<HolderId.ItemEntity>): Set<HolderId> {
        val hinted = suspects.mapNotNull { pile -> restorer.groundWhereabouts.at(pile.uuid)?.let { pile to it.pos } }
        val found = restorer.byRegion(hinted, { it.second }) { _, [pile, _] -> pile.takeIf { it.lies } }
        return suspects - found.filterNotNull().toSet()
    }

    /**
     * One census of the entities [deltas] name. The [respawning] ones are left out,
     * to be asked for once they are there.
     */
    suspend fun locate(deltas: Deltas, respawning: Set<UUID>): EntityCensus {
        val wanted = deltas.filterKeys { (it is HolderId.ItemEntity || it is HolderId.Entity) && it.entityUuid() !in respawning }
        if (wanted.isEmpty()) return EntityCensus.empty
        return withContext(restorer.schedulers.global) { look(wanted) }
    }

    /**
     * [known] and those of [wanted] it says nothing about, asked for now.
     */
    suspend fun completed(known: EntityCensus, wanted: Map<out HolderId, Map<ItemKey, Long>>): EntityCensus {
        val unknown: Deltas = wanted.filterKeys { it.entityUuid().let { uuid -> uuid !in known.at && uuid !in known.missing } }
        if (unknown.isEmpty()) return known
        val late = locate(unknown, emptySet())
        return EntityCensus(known.at + late.at, known.missing + late.missing, known.trackerNeeded + late.trackerNeeded)
    }

    private fun look(wanted: Deltas): EntityCensus {
        val at = HashMap<UUID, HolderId.Block>(wanted.size)
        val missing = HashSet<UUID>()
        val tracker = HashSet<UUID>()
        for ([holder, deltas] in wanted) {
            val uuid = holder.entityUuid() ?: continue
            val entity = server.entity(uuid)
            when {
                // Pickup reused the UUID
                entity != null && (holder !is HolderId.ItemEntity || entity.isPile) -> {
                    at[uuid] = HolderId.Block(entity.at)
                    if (holder is HolderId.Entity && deltas.values.any { it > 0L }) tracker += uuid
                }
                // Folia's global thread often sees nothing two regions away; the last chunk still gets the cargo there
                holder is HolderId.Entity -> restorer.whereabouts.at(uuid)?.let { at[uuid] = it } ?: missing.add(uuid)
                else -> missing += uuid
            }
        }
        return EntityCensus(at, missing, tracker)
    }

    /**
     * What [holders] are and where.
     */
    suspend fun named(holders: Collection<HolderId>): Map<HolderId, String> {
        val blocks = holders.filterIsInstance<HolderId.AtBlock>().map { it to it.pos }
        val named = restorer.byRegion(blocks, { it.second }) { world, [holder, at] ->
            holder to "${readable(world.blockAt(at).data.substringBefore('['))} at ${world.told(at)}"
        }
        val rest = withContext(restorer.schedulers.global) {
            holders.mapNotNull { holder -> nameOf(holder)?.let { holder to it } }
        }
        return (named + rest).toMap()
    }

    /**
     * What the containers, the piles and the entities among [holders] have in them, where they are still there.
     */
    suspend fun contents(holders: Set<HolderId>): Deltas {
        lookForPiles(holders)
        val places = holders.mapNotNull { holder ->
            when (holder) {
                is HolderId.Block -> holder.pos
                is HolderId.ItemEntity -> restorer.groundWhereabouts.at(holder.uuid)?.pos
                is HolderId.Entity -> restorer.whereabouts.at(holder.uuid)?.pos
                else -> null
            }?.let { holder to it }
        }
        return restorer.byRegion(places, { it.second }) { world, [holder, at] -> holder to inside(world, holder, at) }
            .mapNotNull { [holder, held] -> held?.let { holder to it } }.toMap()
    }

    private fun nameOf(holder: HolderId): String? = when (holder) {
        is HolderId.Player -> game.playerName(holder.uuid)?.let { "Player $it" }
        is HolderId.PlayerStash -> game.playerName(holder.uuid)?.let { "Ender chest of $it" }
        is HolderId.Entity, is HolderId.PlacedEntity -> {
            val entity = holder.entityUuid()?.let(server::entity)
            val at = entity?.at ?: holder.entityUuid()?.let(restorer.whereabouts::at)?.pos
            val what = entity?.let { readable(it.type.value) } ?: "Entity"
            at?.let { place -> server.world(place.world)?.let { "$what at ${it.told(place)}" } }
        }
        else -> null
    }

    private fun LiveWorld.told(at: BlockPos): String = "${at.x}, ${at.y}, ${at.z} ($name)"

    private fun readable(id: String): String =
        id.substringAfter(':').replace('_', ' ').replaceFirstChar(Char::uppercase)

    private fun inside(world: LiveWorld, holder: HolderId, at: BlockPos): Map<ItemKey, Long>? {
        if (holder is HolderId.Block) return world.blockAt(at).wholeSlots?.all()?.values?.totals()
        val entity = holder.entityUuid()?.let(server::entity) ?: return null
        entity.points?.let { return mapOf(Experience.KEY to it) }
        return (entity.pile?.let(::listOf) ?: entity.carried()).totals()
    }

    // A pile is remembered when it goes, not while it lies there. After a restart that
    // leaves only looking for it, around the blocks its items came from.
    private suspend fun lookForPiles(holders: Set<HolderId>) {
        val lost = holders.filterIsInstance<HolderId.ItemEntity>()
            .filter { restorer.groundWhereabouts.at(it.uuid) == null }.mapTo(HashSet()) { it.uuid }
        if (lost.isEmpty()) return
        val chunks = HashSet<BlockPos>()
        for ((val world, val x, val z) in holders.mapNotNull { it.blockPos() })
            for (dx in -1..1) for (dz in -1..1)
                chunks += BlockPos(world, (x shr TILE_SHIFT) + dx shl TILE_SHIFT, 0, (z shr TILE_SHIFT) + dz shl TILE_SHIFT)
        val _ = restorer.byRegion(chunks, { it }) { world, at ->
            for (entity in world.entitiesIn(at.x shr TILE_SHIFT, at.z shr TILE_SHIFT)) {
                if (entity.id in lost) restorer.groundWhereabouts.remember(entity.id, entity.place)
            }
        }
    }

    private val HolderId.ItemEntity.lies: Boolean get() = server.entity(uuid)?.isPile == true
}
