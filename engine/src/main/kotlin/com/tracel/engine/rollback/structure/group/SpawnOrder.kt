package com.tracel.engine.rollback.structure.group

import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.world.entity.leashHolder
import com.tracel.engine.model.world.entity.vehicle

/**
 * [spawns] with those that others are tied to first: the leash knot or the vehicle
 * has to be there before what hangs on it.
 */
public suspend fun spawnOrder(
    spawns: List<StructureStep.SpawnEntity>,
    pace: suspend () -> Unit,
): List<StructureStep.SpawnEntity> {
    if (spawns.none { it.shape.extras.leashHolder != null || it.shape.extras.vehicle != null }) return spawns
    val byId = spawns.associateBy { it.entity }
    val ordered = LinkedHashSet<StructureStep.SpawnEntity>()
    for (step in spawns) {
        pace()
        val chain = ArrayDeque(listOf(step))
        val seen = hashSetOf(step.entity)
        var i = 0
        while (i < chain.size) {
            val extras = chain[i++].shape.extras
            for (anchor in listOfNotNull(extras.leashHolder, extras.vehicle)) {
                if (seen.add(anchor)) byId[anchor]?.let(chain::add)
            }
        }
        ordered.addAll(chain.asReversed())
    }
    return ordered.toList()
}
