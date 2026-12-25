package com.tracel.platform.paper.bukkit.world

import com.tracel.engine.common.io.orLog
import com.tracel.platform.common.util.runtime.Tried
import org.bukkit.World
import org.bukkit.block.BlockState
import org.bukkit.plugin.Plugin

/**
 * Writes the snapshot back without physics.
 */
internal fun BlockState.push() {
    runCatching { update(true, false) }.orLog(Tried.BLOCK, type)
}

internal fun World.releaseTicket(cx: Int, cz: Int, plugin: Plugin) {
    runCatching { removePluginChunkTicket(cx, cz, plugin) }.orLog(Tried.CHUNK, "$cx, $cz")
}
