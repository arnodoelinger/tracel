package com.tracel.platform.common.geometry

import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.engine.model.world.packPair
import com.tracel.engine.model.world.pairHi
import com.tracel.engine.model.world.pairLo

/**
 * The chunk a block coordinate falls in, as a `Long`: 32 bits chunk x, 32 bits chunk z.
 */
public fun chunkKey(x: Int, z: Int): Long = packPair(x shr TILE_SHIFT, z shr TILE_SHIFT)

/**
 * X out of a key from [chunkKey].
 */
public fun chunkKeyX(key: Long): Int = pairHi(key)

/**
 * Z out of a key from [chunkKey].
 */
public fun chunkKeyZ(key: Long): Int = pairLo(key)
