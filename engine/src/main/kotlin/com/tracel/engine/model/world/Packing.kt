package com.tracel.engine.model.world

/**
 * Two `Int`s in one `Long`: [hi] in the high 32 bits, [lo] in the low 32.
 */
public fun packPair(hi: Int, lo: Int): Long = (hi.toLong() shl 32) or (lo.toLong() and 0xFFFFFFFFL)

/**
 * The high half out of a key from [packPair].
 */
public fun pairHi(key: Long): Int = (key shr 32).toInt()

/**
 * The low half out of a key from [packPair].
 */
public fun pairLo(key: Long): Int = key.toInt()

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

/**
 * A cell's coordinates in one `Long`: 26 bits [x], 26 bits [z], 12 bits [y]. Equal cells, equal keys.
 */
public fun packCell(x: Int, y: Int, z: Int): Long =
    ((x.toLong() and 0x3FFFFFF) shl 38) or ((z.toLong() and 0x3FFFFFF) shl 12) or (y.toLong() and 0xFFF)

/**
 * X out of a key from [packCell].
 */
public fun unpackCellX(key: Long): Int = (key shr 38).toInt()

/**
 * Y out of a key from [packCell].
 */
public fun unpackCellY(key: Long): Int = (key shl 52 shr 52).toInt()

/**
 * Z out of a key from [packCell].
 */
public fun unpackCellZ(key: Long): Int = (key shl 26 shr 38).toInt()

/**
 * A cell's place in its tile, ordered bottom up.
 */
public fun packInTile(x: Int, y: Int, z: Int): Int = (y shl 8) or ((z and 15) shl 4) or (x and 15)
