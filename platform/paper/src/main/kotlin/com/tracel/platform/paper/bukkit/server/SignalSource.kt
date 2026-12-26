package com.tracel.platform.paper.bukkit.server

import com.tracel.platform.common.server.classes.ServerClass
import org.bukkit.block.data.BlockData
import java.lang.reflect.Method

private class SignalHandles {
    val state: Method = ServerClass.CRAFT_DATA.load().getMethod("getState")
    val source: Method = ServerClass.STATE_BASE.load().getMethod("isSignalSource")
}

private val handles: SignalHandles? by lazy { runCatching(::SignalHandles).getOrNull() }

/**
 * Whether the game takes this block for a source of redstone power. `Paper` does not tell.
 */
internal fun BlockData.isSignalSource(): Boolean = handles?.run { source(state(this@isSignalSource)) as Boolean } == true
