package com.tracel.platform.game.capture

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.platform.common.capture.EntityWrites
import com.tracel.platform.common.capture.RemovalKind
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.causeOr
import com.tracel.platform.common.capture.blockPos
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.tick.tickMap
import com.tracel.platform.common.tick.tickSet
import com.tracel.platform.game.blame.Blame
import com.tracel.platform.game.blame.cell
import com.tracel.platform.game.blame.hit
import com.tracel.platform.game.blame.madeBy
import com.tracel.platform.game.entity.isScenery
import com.tracel.platform.game.entity.logsWorldShape
import com.tracel.platform.game.entity.toShape
import com.tracel.platform.game.origin
import com.tracel.platform.game.worldId
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.decoration.BlockAttachedEntity
import net.minecraft.world.entity.item.PrimedTnt
import java.util.*

private const val RECENT_TICKS = 100L
private const val CHANGING_TICKS = 5L

/**
 * Takes entities that come, change and go to history.
 *
 * Whoever calls knows best who is behind it. The end of an entity is put down to whoever
 * hurt it last. [later] runs its work a tick on, where the entity is by then.
 */
public class EntityCapture(
    private val writes: EntityWrites,
    private val logging: (WorldId) -> LoggingSettings,
    private val triggers: RedstoneTrigger,
    private val later: (entity: Entity, work: () -> Unit) -> Unit,
) {
    private val killers = tickMap<UUID, Blame>(RECENT_TICKS)
    private val changing = tickSet<UUID>(CHANGING_TICKS)

    public val restoring: Boolean get() = writes.restoring

    /**
     * Whether the coming of [entity] is written, or not to be.
     */
    public fun hasCome(entity: Entity): Boolean = writes.hasCome(entity.uuid)

    /**
     * The coming of [entity] is not to be written.
     */
    public fun keepQuiet(entity: UUID): Unit = writes.keepQuiet(entity)

    /**
     * [entity] was not there a moment ago, and it is [by] that it is.
     * It looked like this when it came.
     */
    public fun came(
        entity: Entity,
        by: HolderId?,
        looks: EntityShape = entity.toShape(),
        at: BlockPos = entity.cell,
    ) {
        if (restoring || !entity.logsWorldShape || hasCome(entity)) return
        entity.madeBy = by
        writes.write(
            entity = entity.uuid,
            shape = looks,
            at = at,
            by = by,
            gone = false,
        )
    }

    /**
     * Whoever is behind the end of [entity], should it come soon, is [blame].
     */
    public fun doomed(entity: Entity, blame: Blame) {
        killers.put(entity.uuid, blame)
    }

    /**
     * [entity] goes now. If nobody has hurt it, it is on [otherwise].
     *
     * [born] if it came to the world by itself, so nobody has written that yet.
     */
    public fun gone(entity: Entity, kind: RemovalKind, otherwise: Blame? = null, born: Boolean = false) {
        if (restoring || !entity.logsWorldShape || writes.hasGone(entity.uuid)) return
        // They go with the blast that says it all
        if (entity is PrimedTnt) return
        val struck = HitActor.of(entity.uuid)
        val blame = killers.remove(entity.uuid)
            ?: otherwise
            ?: struck?.takeIf { entity.isScenery }
                ?.let { Blame(it, CauseKind.PROJECTILE.takeIf { HitActor.wasShot(entity.uuid) }) }
            ?: triggers.recentDispenseNear(entity.origin)?.takeIf { entity is BlockAttachedEntity }
                ?.let { Blame(it, CauseKind.DISPENSER) }
        if (!kind.records(entity.isScenery, blame?.who != null)) return
        val world = (entity.level() as ServerLevel).worldId
        if (born && !entity.isScenery) writes.bornUnlogged(entity.uuid, world, entity.tickCount.toLong(), entity::toShape)
        val living = writes.lastSeen(entity.uuid)
        writes.write(
            entity = entity.uuid,
            shape = living ?: entity.toShape(),
            at = living?.blockPos(world) ?: entity.cell,
            by = blame?.who,
            gone = true,
            // Whoever hits a crystal sets it off
            cause = if (entity is EndCrystal && struck != null) CauseKind.EXPLOSION else blame?.cause,
        )
    }

    /**
     * [blame] takes [entity] down to [health].
     */
    public fun hurt(entity: LivingEntity, blame: Blame, health: Float) {
        if (restoring || !entity.logsWorldShape || writes.hasGone(entity.uuid)) return
        if (health > 0) {
            if (logging((entity.level() as ServerLevel).worldId).entityDamage) changing(entity, blame.who, blame.cause)
            return
        }
        writes.dying(entity.uuid, entity::toShape)
        // Who hurt it before is to blame for the fall or the fire that ended it
        val before = entity.lastHurtByPlayer?.takeIf { blame.who !is HolderId.Player }
        if (before != null) doomed(entity, Blame.byPlayer(before.uuid))
        else if (blame.who != null || blame.cause == CauseKind.EXPLOSION) doomed(entity, blame.fatal)
    }

    /**
     * [blame] hits [entity], a stand, a boat, a crystal, and is behind its end if
     * this was it.
     */
    public fun struck(entity: Entity, blame: Blame) {
        if (restoring || !entity.logsWorldShape) return
        val who = blame.who ?: return
        HitActor.hit(entity, who, projectile = blame.cause == CauseKind.PROJECTILE)
        doomed(entity, blame.fatal)
    }

    /**
     * [entity] is about to change, on account of [by]. If it no longer looks as it did,
     * it [was] this.
     */
    public fun changing(entity: Entity, by: HolderId?, cause: CauseKind? = null, was: EntityShape? = null) {
        if (restoring || !entity.logsWorldShape || entity.isRemoved) return
        // Not in the world yet: it is still being read or made
        if ((entity.level() as ServerLevel).getEntity(entity.uuid) !== entity) return
        // A click that puts a name and a leash on is one change
        if (!changing.add(entity.uuid)) return
        val changed = writes.changing(
            entity = entity.uuid,
            before = was ?: entity.toShape(),
            at = entity.cell,
            by = by,
            cause = cause ?: causeOr(by, CauseKind.NATURAL),
        )
        later(entity) {
            changing.remove(entity.uuid)
            changed(entity::toShape)
        }
    }
}
