package com.tracel.platform.fabric

import com.tracel.platform.mod.TracelMod
import net.fabricmc.api.ModInitializer
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents

/**
 * Entry point of `Tracel` on `Fabric`.
 */
@Suppress("UNUSED")
class TracelFabric : ModInitializer {
    override fun onInitialize() {
        val mod = TracelMod(FabricLoads)
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ -> mod.commands(dispatcher) }
        ServerLifecycleEvents.SERVER_STARTING.register(mod::starting)
        ServerLifecycleEvents.SERVER_STOPPING.register { mod.stopping() }
        ServerLifecycleEvents.SERVER_STOPPED.register { mod.stopped() }
        ServerChunkEvents.CHUNK_LOAD.register(mod::loaded)
        ServerChunkEvents.CHUNK_UNLOAD.register { level, chunk -> mod.unloaded(level, chunk) }
        ServerLevelEvents.UNLOAD.register { _, level -> mod.unloaded(level) }
    }
}
