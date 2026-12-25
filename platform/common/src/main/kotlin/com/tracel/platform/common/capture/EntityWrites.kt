package com.tracel.platform.common.capture

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.entity.EntityChange
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.capture.blame.causeOr
import com.tracel.platform.common.tick.tickMap
import com.tracel.platform.common.tick.tickSet
import com.tracel.platform.common.util.whereabouts.EntityWhereabouts
import java.util.*
import kotlin.math.floor

/**
 * Writes entities that came, changed and went, each coming and going once.
 *
 * Keeps how the ones being killed looked while they still stood.
 */
public class EntityWrites(
    private val capture: WorldCapture,
    private val whereabouts: EntityWhereabouts,
) {
    private val came = tickSet<UUID>(RECENT_TICKS)
    private val went = tickSet<UUID>(RECENT_TICKS)
    private val dying = tickMap<UUID, EntityShape>(RECENT_TICKS, capacity = DYING_KEPT)
    private val changing = tickMap<UUID, EntityShape>(CHANGING_TICKS, capacity = DYING_KEPT)

    public val restoring: Boolean get() = capture.restoring

    /**
     * Whether the coming of [entity] is written.
     */
    public fun hasCome(entity: UUID): Boolean = entity in came

    /**
     * Whether the going of [entity] is written.
     */
    public fun hasGone(entity: UUID): Boolean = entity in went

    /**
     * The coming of [entity] is not to be written.
     */
    public fun keepQuiet(entity: UUID) {
        val _ = came.add(entity)
    }

    /**
     * [entity] is about to die looking like this, unless it is still changing: then as before that.
     */
    public fun dying(entity: UUID, shape: () -> EntityShape) {
        dying.put(entity, changing[entity] ?: shape())
    }

    /**
     * How [entity] looked while it still stood, if it is dying or changing. Asked once.
     */
    public fun lastSeen(entity: UUID): EntityShape? = dying.remove(entity) ?: changing[entity]

    /**
     * [entity] came to the world, or is [gone] from it.
     */
    public fun write(
        entity: UUID,
        shape: EntityShape,
        at: BlockPos,
        by: HolderId?,
        gone: Boolean,
        cause: CauseKind? = null,
    ) {
        if (restoring) return
        if (!(if (gone) went else came).add(entity)) return
        if (gone) whereabouts.forget(entity) else whereabouts.remember(entity, HolderId.Block(at.world, at.x, at.y, at.z))
        capture.entity(
            EntityChange(
                action = if (gone) ActionKind.ENTITY_REMOVE else ActionKind.ENTITY_SPAWN,
                cause = cause ?: CommandRun.current?.takeIf { it.who == by }?.cause ?: causeOr(by, CauseKind.NATURAL),
                causedBy = by,
                epochMillis = System.currentTimeMillis(),
                at = at,
                entity = entity,
                before = shape.takeIf { gone },
                after = shape.takeUnless { gone },
            )
        )
    }

    /**
     * [entity], [ticks] old, dies and nobody has written its coming: it came on its own.
     */
    public fun bornUnlogged(entity: UUID, world: WorldId, ticks: Long, shape: () -> EntityShape) {
        if (restoring || entity in came) return
        val looks = dying[entity] ?: shape()
        capture.entity(
            EntityChange(
                action = ActionKind.ENTITY_SPAWN,
                cause = CauseKind.NATURAL,
                causedBy = null,
                epochMillis = System.currentTimeMillis() - ticks * MILLIS_PER_TICK,
                at = looks.blockPos(world),
                entity = entity,
                before = null,
                after = looks,
            )
        )
    }

    /**
     * [entity] looks like this now and is about to change. Call the answer once it has,
     * with how it looks then.
     */
    public fun changing(
        entity: UUID,
        before: EntityShape,
        at: BlockPos,
        by: HolderId?,
        cause: CauseKind = causeOr(by, CauseKind.NATURAL),
    ): (after: () -> EntityShape) -> Unit {
        val epochMillis = System.currentTimeMillis()
        if (changing[entity] == null) changing.put(entity, before)
        return { shape ->
            changing.remove(entity)
            if (!hasGone(entity)) {
                val after = shape()
                if (before != after) capture.entity(
                    EntityChange(
                        action = ActionKind.ENTITY_CHANGE,
                        cause = cause,
                        causedBy = by,
                        epochMillis = epochMillis,
                        at = at,
                        entity = entity,
                        before = before,
                        after = after,
                    )
                )
            }
        }
    }

    companion {
        private const val RECENT_TICKS = 100L
        private const val CHANGING_TICKS = 2L
        private const val DYING_KEPT = 4_096
        private const val MILLIS_PER_TICK = 50L
    }
}

/**
 * The block of [world] this entity is in.
 */
public fun EntityShape.blockPos(world: WorldId): BlockPos = BlockPos(
    world = world,
    x = floor(x).toInt(),
    y = floor(y).toInt(),
    z = floor(z).toInt(),
)
