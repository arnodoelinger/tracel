package com.tracel.platform.common.rollback.structure

import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.orLog
import com.tracel.engine.model.rollback.Despawn
import com.tracel.engine.model.rollback.StructurePass
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.capture.AIR
import com.tracel.platform.common.rollback.block.blockAt
import com.tracel.platform.common.rollback.block.property
import com.tracel.platform.common.rollback.world.Box
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.rollback.world.PARROT
import com.tracel.platform.common.rollback.world.SNOW_GOLEM
import com.tracel.platform.common.rollback.world.short
import com.tracel.platform.common.util.runtime.Tried
import com.tracel.platform.common.util.runtime.Warnings

private const val NEAR = 2.5

/**
 * Takes the entity of [step] out of the world, unless it carries what nobody withdrew.
 */
internal fun StructureRestorer.despawn(world: LiveWorld, step: StructureStep.RemoveEntity, pass: StructurePass): Despawn {
    val here = whereabouts.at(step.entity)?.takeIf { it.world == world.id }
    val x = here?.let { it.x + 0.5 } ?: step.shape.x
    val y = here?.y?.toDouble() ?: step.shape.y
    val z = here?.let { it.z + 0.5 } ?: step.shape.z
    val entity = server.entity(step.entity)
        ?: world.entitiesIn(Box.around(x, y, z, NEAR)).firstOrNull { it.id == step.entity }
        ?: return if (step.shape.type.value == PARROT && world.unshoulder(step.entity, x, y, z)) Despawn.Removed(step.entity)
        else Despawn.Absent
    val name = entity.type.short
    // Found anywhere is not ours to touch: another region owns it now, and a removal from here is swallowed
    if (!entity.isOurs) return Despawn.Refused("the $name has moved into another region since; roll it back from there")
    // Unreadable is not empty: removing the hull would take whatever it carries along
    val cargo = runCatching { entity.carried() }.getOrElse {
        return Despawn.Refused("could not read what the $name carries: ${it.messageOrName()}")
    }
    if (cargo.isNotEmpty()) {
        val what = cargo.joinToString { "${it.name} x${it.count}" }
        if (entity.id in pass.ledgerCargoFor) return Despawn.Refused("$name still holds material nobody withdrew: $what")
        // Ledger has an account this plan never reached
        if (entity.id in pass.ledgerHeldBy) {
            return Despawn.Refused("$name holds material this rollback did not plan to withdraw: $what")
        }
        Warnings.once(logger, "unbooked-cargo:$name") {
            "A $name (${entity.id}) holds $what with no Entity account. The hull is still removed."
        }
    }
    entity.strip()
    if (entity.type.value == SNOW_GOLEM) runCatching { clearTrail(world, entity.at) }.orLog(Tried.BLOCK)
    runCatching { entity.remove() }.orLog(Tried.ENTITY)
    // Only what really went is journaled: undo respawns every entity recorded as removed
    return if (entity.isHere) Despawn.Refused("the $name could not be removed") else Despawn.Removed(entity.id)
}

private fun clearTrail(world: LiveWorld, at: BlockPos) {
    for (y in at.y downTo at.y - 1) {
        if (world.blockAt(at.x, y, at.z).data.property("layers") == null) continue
        world.paint(at.x, y, at.z, AIR.data.value)
        world.fixSnowy(at.x, y - 1, at.z, false)
    }
}
