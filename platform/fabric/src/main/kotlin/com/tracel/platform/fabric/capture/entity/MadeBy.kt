package com.tracel.platform.fabric.capture.entity

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.capture.blame.Struck
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.minecraft.core.UUIDUtil
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT
import java.util.*

private val MADE_BY: AttachmentType<UUID> =
    AttachmentRegistry.createPersistent(Identifier.fromNamespaceAndPath("tracel", "made_by"), UUIDUtil.STRING_CODEC)

private val NOBODY = UUID(0, 0)

private class StruckEntity(private val entity: Entity) : Struck {
    override val uuid: UUID get() = entity.uuid
    override val now: Long get() = entity.level().gameTime
    override val fused: Boolean get() = (entity as? MinecartTNT)?.isPrimed == true
}

internal fun HitActor.hit(entity: Entity, by: HolderId, projectile: Boolean = false) =
    hit(StruckEntity(entity), by, projectile)

internal var Entity.madeBy: HolderId?
    get() = getAttached(MADE_BY)?.takeIf { it != NOBODY }?.let(HolderId::Player)
    set(by) {
        setAttached(MADE_BY, (by as? HolderId.Player)?.uuid ?: NOBODY)
    }

internal val Entity.isKnown: Boolean get() = hasAttached(MADE_BY)

internal fun registerMarks() {
    val _ = MADE_BY
}
