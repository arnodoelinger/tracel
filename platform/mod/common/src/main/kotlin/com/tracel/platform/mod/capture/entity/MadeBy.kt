package com.tracel.platform.mod.capture.entity

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.capture.blame.Struck
import com.tracel.platform.mod.loader.LOADER
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT
import java.util.*

private val NOBODY = UUID(0, 0)

private class StruckEntity(private val entity: Entity) : Struck {
    override val uuid: UUID get() = entity.uuid
    override val now: Long get() = entity.level().gameTime
    override val fused: Boolean get() = (entity as? MinecartTNT)?.isPrimed == true
}

internal fun HitActor.hit(entity: Entity, by: HolderId, projectile: Boolean = false) =
    hit(StruckEntity(entity), by, projectile)

internal var Entity.madeBy: HolderId?
    get() = LOADER.marked(this)?.takeIf { it != NOBODY }?.let(HolderId::Player)
    set(by) {
        LOADER.mark(this, (by as? HolderId.Player)?.uuid ?: NOBODY)
    }

internal val Entity.isKnown: Boolean get() = LOADER.marked(this) != null
