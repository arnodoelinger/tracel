package com.tracel.platform.paper.bukkit.rollback.material

import com.tracel.annotations.Throttled
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.ApplyResult
import com.tracel.engine.model.rollback.EntityCensus
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.Spill
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.rollback.material.HolderRun
import com.tracel.engine.rollback.world.SharedSink
import com.tracel.platform.paper.bukkit.rollback.material.apply.applyHolder
import com.tracel.platform.paper.bukkit.rollback.material.holder.layoutsFor
import com.tracel.platform.paper.bukkit.rollback.material.holder.restoreEntityCargo
import com.tracel.platform.paper.bukkit.rollback.material.holder.restoreGroundItems
import com.tracel.platform.paper.bukkit.rollback.material.item.WornStacks
import com.tracel.platform.paper.bukkit.world.ownsChunkAt
import com.tracel.platform.paper.rollback.MaterialRestorer
import com.tracel.platform.paper.services.monitoring.Throttle
import com.tracel.platform.paper.util.geometry.regionKey
import kotlinx.coroutines.withContext
import org.bukkit.World

/**
 * The hands of one restore: the game's side of every holder kind, and the worn stacks they share.
 */
internal class MaterialRun(
    private val restorer: MaterialRestorer,
    private val job: RollbackJobId,
    private val asOf: Long?,
    private val forms: Map<ItemKey, ByteArray>,
    private val gone: Set<HolderId>,
    private val census: EntityCensus,
    private val sink: SharedSink<Spill>,
) : HolderRun {
    private val worn = WornStacks()

    override suspend fun ground(holders: Map<HolderId.ItemEntity, Map<ItemKey, Long>>) =
        restorer.restoreGroundItems(
            work = holders,
            gone = gone,
            census = census,
            forms = forms,
            sink = sink,
            worn = worn,
        )

    override suspend fun cargo(holders: Map<HolderId.Entity, Map<ItemKey, Long>>) =
        withContext(restorer.layoutsFor(holders.keys, asOf)) {
            restorer.restoreEntityCargo(holders, forms, gone, census, sink, asOf, worn)
        }

    override fun placeOf(holder: HolderId): Any = holder.regionKey()

    override suspend fun inPlace(
        group: List<Map.Entry<HolderId, Map<ItemKey, Long>>>,
        one: suspend (HolderId, Map<ItemKey, Long>) -> Pair<HolderId, ApplyResult>,
    ): List<Pair<HolderId, ApplyResult>> {
        val layouts = restorer.layoutsFor(group.map { it.key }.filterIsInstance<HolderId.Block>(), asOf)
        val each = suspend { group.map { [holder, nonZero] -> one(holder, nonZero) } }

        suspend fun inTurns(at: HolderId.Block): List<Pair<HolderId, ApplyResult>> =
            restorer.applyInTurns(BlockPos(at.world, at.x, at.y, at.z), group, one) ?: each()
        return when (val first = group.first().key) {
            is HolderId.Block -> withContext(layouts) { inTurns(first) }

            is HolderId.PlacedBlock -> {
                val at = HolderId.Block(first.world, first.x, first.y, first.z)
                withContext(layouts) { inTurns(at) }
            }

            else -> withContext(layouts) { each() }
        }
    }

    override suspend fun apply(holder: HolderId, deltas: Map<ItemKey, Long>): ApplyResult =
        restorer.applyHolder(holder, deltas, forms, job, sink, asOf, worn)
}

/**
 * One region's holders, a turn at a time; the ones in another region go there for a turn of their own.
 */
@Throttled
internal suspend fun MaterialRestorer.applyInTurns(
    throttle: Throttle,
    world: World,
    group: List<Map.Entry<HolderId, Map<ItemKey, Long>>>,
    one: suspend (HolderId, Map<ItemKey, Long>) -> Pair<HolderId, ApplyResult>,
): List<Pair<HolderId, ApplyResult>> {
    val out = ArrayList<Pair<HolderId, ApplyResult>>(group.size)
    for ([holder, nonZero] in group) {
        throttle.yieldIfSpent()
        val cell = when (holder) {
            is HolderId.Block -> holder
            is HolderId.PlacedBlock -> HolderId.Block(holder.world, holder.x, holder.y, holder.z)
            else -> null
        }
        out += if (cell == null || ownsChunkAt(world, cell.x, cell.z)) one(holder, nonZero)
        else throttle.elsewhere(schedulers.region(cell), cell.x shr 4, cell.z shr 4) { one(holder, nonZero) }
    }
    return out
}
