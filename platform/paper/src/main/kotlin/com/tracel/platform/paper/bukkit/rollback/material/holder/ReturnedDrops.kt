package com.tracel.platform.paper.bukkit.rollback.material.holder

import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.rollback.ApplyResult
import com.tracel.model.rollback.Spill
import com.tracel.model.world.BlockPos
import com.tracel.platform.paper.bukkit.item.Experience
import com.tracel.platform.paper.bukkit.rollback.material.item.stackFor
import com.tracel.platform.paper.bukkit.rollback.material.item.stacksOf
import com.tracel.platform.paper.bukkit.rollback.material.spill.recordSpilled
import com.tracel.platform.paper.bukkit.world.worldOf
import com.tracel.platform.paper.listener.support.drop.dropTracked
import com.tracel.platform.paper.listener.support.drop.dropTrackedOrb
import com.tracel.platform.paper.rollback.MaterialRestorer
import com.tracel.platform.paper.util.whereabouts.Spot
import org.bukkit.Location
import kotlin.math.floor

private const val HIGHEST_LIFT = 2

/**
 * Respawn a consumed drop.
 */
internal suspend fun MaterialRestorer.spawnReturnedDrops(
    work: Map<HolderId.ItemEntity, Map<ItemKey, Long>>,
    respawnAt: Map<HolderId.ItemEntity, HolderId>,
    forms: Map<ItemKey, ByteArray>,
    sink: MutableCollection<Spill>,
): List<Pair<HolderId, ApplyResult>> {
    val out = ArrayList<Pair<HolderId, ApplyResult>>()

    // Resolve coords before grouping. Two throws share origin-of-nowhere (UNATTRIBUTED /
    // a UUID with no BlockPos). Group by that shared nothing and Folia sends both to one
    // region thread while they actually lay a thousand blocks apart — wrong region, missed
    // spawn, ledger holding a ghost pile. Each drop's last remembered cell is the group key.
    val placed = ArrayList<Pile>(work.size)
    for ([holder, deltas] in work) {
        // Where it lay, and only if nobody knows, where its items come from
        val where = services.listeners.groundWhereabouts.at(holder.uuid) ?: respawnAt[holder]?.toBlockHolder()
        if (where == null) out += holder to ApplyResult.Failed("nowhere to put the drop back")
        else placed += Pile(holder, deltas, where)
    }
    out += eachPile(placed) { pile ->
        spawnReturnedDrop(
            vanished = pile.holder,
            deltas = pile.deltas,
            at = pile.at,
            forms = forms,
            sink = sink,
        )?.let { ApplyResult.Failed(it) }
    }
    return out
}

/**
 * Spawns one drop pile at [at] for every positive key in [deltas], tracked in [sink]
 * for later spill accounting.
 */
internal fun MaterialRestorer.spawnReturnedDrop(
    vanished: HolderId.ItemEntity,
    deltas: Map<ItemKey, Long>,
    at: HolderId.Block,
    forms: Map<ItemKey, ByteArray>,
    sink: MutableCollection<Spill>,
): String? {
    val world = worldOf(at.world) ?: return "world is not loaded"
    val spot = services.listeners.groundWhereabouts.spotOf(vanished.uuid)
        ?.takeIf { floor(it.x).toInt() == at.x && floor(it.y).toInt() == at.y && floor(it.z).toInt() == at.z }
        ?: Spot(at.x + 0.5, at.y.toDouble(), at.z + 0.5)
    val lift = (0..HIGHEST_LIFT).firstOrNull { world.getBlockAt(at.x, at.y + it, at.z).isPassable } ?: 0
    val loc = Location(world, spot.x, if (lift == 0) spot.y else at.y + lift.toDouble(), spot.z)
    val where = BlockPos(at.world, at.x, at.y, at.z)
    val spilled = ArrayList<Spill>()
    try {
        for ([itemKey, qty] in deltas) {
            if (qty <= 0L) continue
            if (Experience.isExperience(itemKey)) {
                spilled += Spill(vanished, services.dropTrackedOrb(qty, itemKey, world, loc), where)
                continue
            }
            val template = stackFor(itemKey, 1, forms[itemKey]) ?: return "unknown material ${itemKey.material}"
            for (stack in stacksOf(qty, template)) {
                spilled += Spill(vanished, services.dropTracked(stack, itemKey, world, loc, still = true), where)
            }
        }
    } finally {
        sink += spilled
        recordSpilled(vanished, where, spilled)
    }
    return null
}
