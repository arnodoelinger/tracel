package com.tracel.platform.common.rollback.preview

import com.tracel.api.rollback.PlannedBlock
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.packCell
import com.tracel.platform.common.server.Viewer
import com.tracel.platform.common.server.Viewers
import java.util.*
import java.util.concurrent.ConcurrentHashMap

private const val HALF_TICKS = 20L

/**
 * What a player is shown of a rollback, and nothing anybody else sees.
 *
 * The world is not touched, and what is there is shown again when the time is up.
 */
public class Ghosts(private val viewers: Viewers) {
    private val shown = ConcurrentHashMap<UUID, Ghost>()

    private class Ghost(val world: WorldId, val blocks: Map<Long, String>)

    /**
     * Shows [player] alone what [changes] would do, for [seconds]. Entities and items have no ghost.
     *
     * @return how many blocks were drawn.
     */
    public fun show(player: UUID, changes: List<PlannedBlock>, seconds: Int): Int {
        val viewer = viewers[player] ?: return 0
        val world = viewer.world
        val blocks = changes.filter { it.place.world == world.uuid }
            .associate { packCell(it.place.x, it.place.y, it.place.z) to it.becomes }
        if (blocks.isEmpty()) return 0
        viewer.after(0) {
            clear(player, viewer)
            val ghost = Ghost(world, blocks)
            shown[player] = ghost
            blink(player, viewer, ghost, left = seconds * 20 / HALF_TICKS, on = true)
        }
        return blocks.size
    }

    private fun blink(player: UUID, viewer: Viewer, ghost: Ghost, left: Long, on: Boolean) {
        if (shown[player] !== ghost) return
        if (left <= 0 || viewer.world != ghost.world) return clear(player, viewer)
        if (on) viewer.show(ghost.blocks) else viewer.showReal(ghost.world, ghost.blocks.keys)
        viewer.after(HALF_TICKS, gone = { val _ = shown.remove(player, ghost) }) { blink(player, viewer, ghost, left - 1, !on) }
    }

    private fun clear(player: UUID, viewer: Viewer) {
        val ghost = shown.remove(player) ?: return
        if (viewer.world == ghost.world) viewer.showReal(ghost.world, ghost.blocks.keys)
    }
}
