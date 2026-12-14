package com.tracel.platform.paper.bukkit.world

import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.util.runtime.Tried
import org.bukkit.World
import org.bukkit.block.BlockState
import org.bukkit.plugin.Plugin

/**
 * Writes the snapshot back without physics.
 */
internal fun BlockState.push() {
    runCatching { update(true, false) }.orLog(Tried.BLOCK, type)
}

/**
 * Asking for a chunk's entities makes the server load them.
 */
internal fun World.loadEntities(cx: Int, cz: Int) {
    runCatching { getChunkAt(cx, cz).entities }.orLog(Tried.CHUNK, "$cx, $cz")
}

internal fun World.releaseTicket(cx: Int, cz: Int, plugin: Plugin) {
    runCatching { removePluginChunkTicket(cx, cz, plugin) }.orLog(Tried.CHUNK, "$cx, $cz")
}
