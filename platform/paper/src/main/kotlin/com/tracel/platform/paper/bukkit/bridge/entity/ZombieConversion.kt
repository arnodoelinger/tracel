package com.tracel.platform.paper.bukkit.bridge.entity

import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.util.runtime.Tried
import org.bukkit.entity.Entity
import org.bukkit.entity.Zombie
import org.bukkit.entity.ZombieVillager

/**
 * Abort in-flight type changes after an `NBT` spawn.
 *
 * A restored zombie may still be drowning into a drowned, or a zombie
 * villager finishing a golden-apple cure. Either replaces the entity on
 * the next tick.
 *
 * [Zombie.stopDrowning] is the drowning path. Curing a [ZombieVillager]
 * still goes through [Zombie.setConversionTime]: any negative value aborts
 * without converting.
 *
 * @see Zombie.setConversionTime
 */
internal object ZombieConversion {
    private const val ABORT = -1

    fun halt(entity: Entity) {
        if (entity !is Zombie) return
        runCatching { entity.stopDrowning() }.orLog(Tried.LOOKS)
        runCatching { entity.conversionTime = ABORT }.orLog(Tried.LOOKS)
    }
}
