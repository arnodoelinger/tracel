package com.tracel.platform.mod.capture.block

import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.game.blame.blaster
import com.tracel.platform.mod.capture.Act
import net.minecraft.world.level.Explosion

/**
 * The [explosion] as something the game is busy with. Whoever set it off is remembered
 * for those that follow.
 */
internal fun RedstoneTrigger.blastOf(explosion: Explosion): Act.Blast {
    val breaks = explosion.blockInteraction.let {
        it == Explosion.BlockInteraction.DESTROY || it == Explosion.BlockInteraction.DESTROY_WITH_DECAY
    }
    val by = blaster(
        level = explosion.level(),
        from = explosion.center(),
        source = explosion.directSourceEntity,
        breaks = breaks,
    )
    return Act.Blast(by, harmless = !breaks)
}
