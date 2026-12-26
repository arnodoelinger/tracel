package com.tracel.platform.paper.listener.world.entity

import org.bukkit.entity.Creeper
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityRemoveEvent

internal fun Creeper.isMidDetonation(cause: EntityRemoveEvent.Cause): Boolean =
    cause == EntityRemoveEvent.Cause.EXPLODE || runCatching { isIgnited }.getOrDefault(false) ||
            lastDamageCause?.cause == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION ||
            lastDamageCause?.cause == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
