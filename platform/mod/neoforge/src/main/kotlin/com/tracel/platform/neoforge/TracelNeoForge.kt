package com.tracel.platform.neoforge

import com.tracel.platform.mod.TracelMod
import net.minecraft.server.level.ServerLevel
import net.neoforged.bus.api.Event
import net.neoforged.bus.api.IEventBus
import net.neoforged.fml.common.Mod
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.RegisterCommandsEvent
import net.neoforged.neoforge.event.level.ChunkEvent
import net.neoforged.neoforge.event.level.LevelEvent
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.neoforge.event.server.ServerStoppingEvent
import net.neoforged.neoforge.server.permission.events.PermissionGatherEvent

/**
 * Entry point of `Tracel` on `NeoForge`.
 */
@Suppress("UNUSED")
@Mod("tracel")
class TracelNeoForge(ours: IEventBus) {
    init {
        val mod = TracelMod(NeoForgeLoads)
        NeoForgeLoads.register(ours)
        on<PermissionGatherEvent.Nodes> { it.addNodes(NeoForgeRights.nodes) }
        on<RegisterCommandsEvent> { mod.commands(it.dispatcher) }
        on<ServerAboutToStartEvent> { mod.starting(it.server) }
        on<ServerStoppingEvent> { mod.stopping() }
        on<ServerStoppedEvent> { mod.stopped() }
        on<ChunkEvent.Load> { event -> (event.level as? ServerLevel)?.let { mod.loaded(it, event.chunk, event.isNewChunk) } }
        on<ChunkEvent.Unload> { event -> (event.level as? ServerLevel)?.let { mod.unloaded(it, event.chunk) } }
        on<LevelEvent.Unload> { event -> (event.level as? ServerLevel)?.let(mod::unloaded) }
    }

    private inline fun <reified E : Event> on(crossinline /* By the time the event comes, there is nowhere to return to */ work: (E) -> Unit) =
        NeoForge.EVENT_BUS.addListener(E::class.java) { work(it) }
}
