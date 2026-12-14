package com.tracel.platform.paper.listener

import com.tracel.platform.paper.listener.material.inventory.CraftListener
import com.tracel.platform.paper.listener.material.inventory.HandMutationListener
import com.tracel.platform.paper.listener.material.inventory.InventoryClickListener
import com.tracel.platform.paper.listener.material.inventory.WearListener
import com.tracel.platform.paper.listener.material.item.*
import com.tracel.platform.paper.listener.material.machine.CopperGolemListener
import com.tracel.platform.paper.listener.material.machine.DispenseListener
import com.tracel.platform.paper.listener.material.machine.HopperListener
import com.tracel.platform.paper.listener.material.machine.JukeboxPlaylistListener
import com.tracel.platform.paper.listener.material.machine.SmeltListener
import com.tracel.platform.paper.listener.material.place.BlockListener
import com.tracel.platform.paper.listener.material.place.ContainerListener
import com.tracel.platform.paper.listener.material.place.HarvestListener
import com.tracel.platform.paper.listener.material.recipe.CauldronListener
import com.tracel.platform.paper.listener.material.recipe.CompostListener
import com.tracel.platform.paper.listener.session.*
import com.tracel.platform.paper.listener.world.cell.*
import com.tracel.platform.paper.listener.world.chronicle.ChronicleListener
import com.tracel.platform.paper.listener.world.chronicle.GenesisListener
import com.tracel.platform.paper.listener.world.chronicle.UnseenListener
import com.tracel.platform.paper.listener.world.entity.EntityLifecycleListener
import com.tracel.platform.paper.listener.world.entity.ExplosionListener
import com.tracel.platform.paper.listener.world.entity.RedstoneListener
import com.tracel.platform.paper.services.TracelServices

/**
 * Listener registration list.
 */
internal fun listenersOf(services: TracelServices): List<TracelListener> {
    val logging = services.logging
    return buildList {
        if (logging.blocks) addAll(blockListeners(services))
        if (logging.blocks) add(ChronicleListener(services, services.storage.chronicle))
        services.capturing.unseen?.let { add(UnseenListener(services, it)) }
        services.capturing.genesis?.let { add(GenesisListener(services, it)) }
        if (logging.entities) addAll(entityListeners(services))
        if (logging.items) addAll(itemListeners(services))
        if (logging.events) add(ActorEventListener(services))
        addAll(sessionListeners(services))
    }
}

/**
 * Cells, and the items that go with placing and breaking them.
 */
private fun blockListeners(services: TracelServices): List<TracelListener> = listOf(
    BlockChangeListener(services),
    NaturalChangeListener(services),
    BlockInteractListener(services),
    PistonListener(services),
    StructureCommandListener(services),
    ExplosionListener(services),
    RedstoneListener(services),
    BlockListener(services),
    ContainerListener(services),
    HarvestListener(services),
)

/**
 * Entity lifecycles, and what mobs carry and drop.
 */
private fun entityListeners(services: TracelServices): List<TracelListener> = listOf(
    EntityLifecycleListener(services),
    EntityCargoListener(services),
    DeathListener(services),
)

/**
 * Lots moving between holders, apart from the blocks and mobs above.
 */
private fun itemListeners(services: TracelServices): List<TracelListener> = listOf(
    // Inventories
    InventoryClickListener(services),
    HandMutationListener(services),
    CraftListener(services),
    WearListener(services),

    // Machines
    HopperListener(services),
    DispenseListener(services),
    CopperGolemListener(services),
    JukeboxPlaylistListener(services),
    SmeltListener(services),

    // Items
    ItemEntityListener(services),
    ExperienceListener(services),
    ProjectileListener(services),
    LootCaptureListener(services),

    // Recipes
    CauldronListener(services),
    CompostListener(services),
)

/**
 * The inspect wand, the scrub wheel, offline rollback
 * deliveries, snapshot eviction.
 *
 * Always on.
 */
private fun sessionListeners(services: TracelServices): List<TracelListener> = listOf(
    InspectListener(services),
    ScrubListener(services),
    PendingDeliveryListener(services),
    SnapshotEvictionListener(services),
    TickBoundaryListener(services),
    FreezeGuardListener(services),
    FluidFreezeListener(services),
    GapCommandListener(services),
)
