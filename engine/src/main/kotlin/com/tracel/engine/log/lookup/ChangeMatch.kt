package com.tracel.engine.log.lookup

import com.tracel.model.world.block.BlockShape
import com.tracel.model.world.entity.EntityShape

/**
 * What only the game can read: the words on a sign, the name on a mob.
 */
public interface ChangeMatch {
    public fun block(shape: BlockShape): Boolean

    public fun entity(shape: EntityShape): Boolean

    public fun event(text: String): Boolean
}
