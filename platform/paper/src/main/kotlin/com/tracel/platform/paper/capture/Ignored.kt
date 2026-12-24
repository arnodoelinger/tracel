package com.tracel.platform.paper.capture

import com.tracel.engine.capture.material.LeftOut
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.paper.cartridges.common.AirBlock
import com.tracel.platform.paper.config.LoggingSettings
import org.bukkit.Bukkit
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The blocks, items and players the config keeps out of the history.
 */
internal class Ignored(private val logging: LoggingSettings) : LeftOut {
    private val materials = logging.ignoredItems.mapTo(HashSet()) { it.substringAfter(':').uppercase() }
    private val known = ConcurrentHashMap<UUID, Boolean>()

    override fun item(key: ItemKey): Boolean = materials.isNotEmpty() && key.material in materials

    override fun holder(holder: HolderId): Boolean = when (holder) {
        is HolderId.Player -> player(holder.uuid)
        is HolderId.PlayerStash -> player(holder.uuid)
        else -> false
    }

    fun player(uuid: UUID): Boolean {
        if (logging.ignoredPlayers.isEmpty()) return false
        known[uuid]?.let { return it }
        val name = Bukkit.getPlayer(uuid)?.name ?: Bukkit.getOfflinePlayer(uuid).name
        val ignored = uuid.toString() in logging.ignoredPlayers || name?.lowercase() in logging.ignoredPlayers
        if (name != null) known[uuid] = ignored
        return ignored
    }

    fun edit(edit: BlockEdit): Boolean = logging.ignoredBlocks.isNotEmpty() && nothing(edit.before) && nothing(edit.after)

    private fun nothing(shape: BlockShape): Boolean {
        val id = shape.data.value.substringBefore('[')
        return id in logging.ignoredBlocks || AirBlock.entries.any { it.id == id }
    }
}
