package com.tracel.platform.paper.services

import com.tracel.platform.paper.api.addon.Extensions
import com.tracel.platform.paper.cartridges.fluid.warmFluidShapes
import com.tracel.engine.rollback.RollbackGenius
import com.tracel.engine.rollback.material.DeliveryQueue
import com.tracel.engine.rollback.material.MaterialRestoration
import com.tracel.platform.paper.bukkit.rollback.material.item.WornStacks
import com.tracel.engine.rollback.SignaledRollbacks
import com.tracel.engine.rollback.composer.RollbackComposer
import com.tracel.platform.paper.rollback.TracelRollback
import com.tracel.platform.paper.rollback.MaterialRestorer
import com.tracel.engine.rollback.foreign.ForeignRestoration
import com.tracel.platform.paper.rollback.ForeignRestorer
import com.tracel.platform.paper.rollback.StructureRestorer
import com.tracel.engine.rollback.structure.StructureRestoration
import com.tracel.engine.rollback.structure.fluid.FluidFreeze

/**
 * The side of the plugin that puts the world back.
 */
class RestoreServices(services: TracelServices) {
    val restorer: MaterialRestorer = MaterialRestorer(services)
    val material: MaterialRestoration = MaterialRestoration(restorer)
    val deliveries: DeliveryQueue = DeliveryQueue(
        services.storage.unit, services.storage.pendingDeliveries, services.storage.pendingWear,
        services.storage.jobs, material, WornStacks::wears,
    )
    val structureRestorer: StructureRestorer = StructureRestorer(services)
    val structure: StructureRestoration = StructureRestoration(structureRestorer)
    val composite: RollbackGenius =
        SignaledRollbacks(
            ForeignRestoration(ForeignRestorer(services, Extensions.live), RollbackComposer(TracelRollback(services), structure, material, material)),
            Extensions.live,
        )
    internal val fluidFreeze: FluidFreeze = FluidFreeze()

    /**
     * Tables the rollback path would otherwise build on a region thread the first time it needs them.
     */
    fun warmRollback() = warmFluidShapes()
}
