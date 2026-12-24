package com.tracel.platform.paper.listener.support.flow

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.holder.SourceKind
import org.bukkit.GameMode
import org.bukkit.entity.Player

val CREATIVE_SOURCE: HolderId.Source = HolderId.Source(SourceKind.CREATIVE)

val CREATIVE_SINK: HolderId.Sink = HolderId.Sink(SinkKind.CREATIVE)

/**
 * Spectator inventories are unused.
 *
 * Creative is a real holder: treating it otherwise emptied chests on rollback and
 * compensated nobody (menu mint / drag-off burn stay on the player).
 */
fun Player.isLedgeredHolder(): Boolean = gameMode != GameMode.SPECTATOR
