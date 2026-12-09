package com.tracel.plugin.bukkit.block

import com.tracel.annotations.Unstable
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Container
import org.bukkit.block.Jukebox
import org.bukkit.inventory.Inventory

/**
 * A jukebox under a chest plays the chest's discs one after another:
 * at the end of a song, or as soon as it stands empty, it swaps its
 * disc with the chest's next one.
 */
@Unstable
internal object JukeboxPlaylist {
    private const val MODE = "playlist_mode=true"

    /**
     * The chest [jukebox] plays from, or `null` when it is not in a playlist.
     */
    fun source(jukebox: Block): Container? {
        if (!jukebox.inPlaylist()) return null
        return jukebox.getRelative(BlockFace.UP).getState(false) as? Container
    }

    /**
     * The inventory of the jukebox that plays from [container],
     * or `null` when none does.
     */
    fun player(container: Block): Inventory? {
        val below = container.getRelative(BlockFace.DOWN)
        if (!below.inPlaylist()) return null
        return (below.getState(false) as? Jukebox)?.inventory
    }

    private fun Block.inPlaylist(): Boolean = type == Material.JUKEBOX && MODE in blockData.asString
}
