package com.tracel.platform.paper.bukkit.bridge.entity

import com.tracel.engine.common.io.orLog
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.capture.blame.Struck
import com.tracel.platform.common.util.runtime.Tried
import com.tracel.platform.paper.bukkit.server.BlockClock
import org.bukkit.NamespacedKey
import org.bukkit.entity.Entity
import org.bukkit.entity.minecart.ExplosiveMinecart
import org.bukkit.persistence.PersistentDataType
import java.util.*

private val MADE_BY = NamespacedKey("tracel", "made_by")

private class StruckEntity(private val entity: Entity) : Struck {
    override val uuid: UUID get() = entity.uniqueId
    override val now: Long get() = BlockClock.now(entity.world)
    override val fused: Boolean get() = (entity as? ExplosiveMinecart)?.isIgnited == true
}

internal fun HitActor.hit(entity: Entity, by: HolderId, projectile: Boolean = false) =
    hit(StruckEntity(entity), by, projectile)

internal fun HitActor.of(entity: Entity): HolderId? = of(entity.uniqueId)

/**
 * Whose this entity is, by the mark its maker left on it.
 */
internal var Entity.madeBy: HolderId?
    get() = runCatching {
        persistentDataContainer.get(MADE_BY, PersistentDataType.STRING)?.let { HolderId.Player(UUID.fromString(it)) }
    }.getOrNull()
    set(by) {
        val player = by as? HolderId.Player ?: return
        runCatching {
            persistentDataContainer.set(MADE_BY, PersistentDataType.STRING, player.uuid.toString())
        }.orLog(Tried.ENTITY)
    }
