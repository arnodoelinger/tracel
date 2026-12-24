package com.tracel.engine.model.rollback

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.entity.EntityShape
import java.util.*

/**
 * One thing a rollback has to do to the world's shape: put a block back, put an entity back, or take one away.
 */
public sealed interface StructureStep {
    public val at: BlockPos

    /**
     * Puts [target] back at [at].
     *
     * [expected] is the state currently recorded at this position. If it changed since the plan
     * was created, the step is rejected instead of overwriting somebody else's changes.
     */
    public data class SetBlock(
        override val at: BlockPos,
        public val target: BlockShape,
        public val expected: BlockShape,
    ) : StructureStep

    /**
     * Spawns [entity] with [shape].
     *
     * [expected] is the entity's current recorded shape, or null if it no longer exists.
     * It is used to build the inverse step and to detect changes made after the plan was created.
     */
    public data class SpawnEntity(
        override val at: BlockPos,
        public val entity: UUID,
        public val shape: EntityShape,
        public val expected: EntityShape? = null,
    ) : StructureStep

    /**
     * Removes [entity], preserving its [shape] so the step can be undone.
     *
     * This is used for entities created inside the rollback window.
     */
    public data class RemoveEntity(
        override val at: BlockPos,
        public val entity: UUID,
        public val shape: EntityShape,
    ) : StructureStep
}

/**
 * The placed holder a job's plan names this step's block or entity by.
 */
public fun StructureStep.placedHolder(): HolderId = when (this) {
    is StructureStep.SetBlock -> HolderId.PlacedBlock(at.world, at.x, at.y, at.z)
    is StructureStep.SpawnEntity -> HolderId.PlacedEntity(entity)
    is StructureStep.RemoveEntity -> HolderId.PlacedEntity(entity)
}

/**
 * Swap expected / target so apply-then-inverse is identity.
 */
public fun StructureStep.inverse(): StructureStep = when (this) {
    is StructureStep.SetBlock -> StructureStep.SetBlock(at, expected, target)
    is StructureStep.SpawnEntity ->
        if (expected == null) StructureStep.RemoveEntity(at, entity, shape)
        else StructureStep.SpawnEntity(at, entity, expected, shape)

    is StructureStep.RemoveEntity -> StructureStep.SpawnEntity(at, entity, shape)
}

/**
 * How one structure pass writes.
 *
 * Defaults are what undo wants; forward apply spells every knob out.
 */
public data class StructurePass(
    val force: Boolean = true,
    val dumpHeldCargo: Boolean = force,
    val driftOnly: Boolean = false,
    val keepCargoFor: Set<UUID> = emptySet(),
    val ledgerCargoFor: Set<UUID> = emptySet(),
    val ledgerHeldBy: Set<UUID> = emptySet(),
)

/**
 * A whole rollback in the only order that works: [create] what has to appear,
 * then the [material] moves, then [destroy] what has to go.
 *
 * Reverse that and, for one, a container comes back empty.
 */
public data class CompositeRollbackPlan(
    public val create: List<StructureStep>,
    public val material: RollbackPlan,
    public val destroy: List<StructureStep>,
) {
    public val structureCount: Int get() = create.size + destroy.size
    public val isEmpty: Boolean get() = create.isEmpty() && destroy.isEmpty() && material.steps.isEmpty()
}
