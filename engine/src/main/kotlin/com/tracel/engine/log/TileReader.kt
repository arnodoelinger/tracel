package com.tracel.engine.log

import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.ChangeSubject
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.engine.model.world.WorldChange
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.packInTile

/**
 * Takes the block changes of one tile as they are read, oldest first,
 * and makes a [T] of them.
 */
public interface TileReader<out T : Any> {
    /**
     * One change. [before] and [after] are places in the tile's shapes,
     * [marks] says what is known about it.
     */
    public fun row(seq: Long, cell: Int, before: Int, after: Int, marks: Int)

    /**
     * Done with this tile.
     */
    public fun done(): T

    companion {
        public const val PICKED: Int = 1
        public const val BY_WORLD: Int = 2
        public const val CLICK: Int = 4
    }
}

/**
 * Gives every tile a reader of its own. Tiles are read many at once.
 */
public fun interface TileReaders<out T : Any> {
    /**
     * The reader of one tile. [shapes] fills up as the changes come in.
     */
    public fun open(world: WorldId, tileX: Int, tileZ: Int, shapes: List<BlockShape>): TileReader<T>
}

/**
 * Has [readers] go over the blocks among these changes, every one of them picked.
 */
internal fun <T : Any> List<WorldChange>.readTiles(readers: TileReaders<T>): List<T> {
    val slots = HashMap<BlockShape, Int>()
    val shapes = ArrayList<BlockShape>()
    fun slotOf(shape: BlockShape) = slots.getOrPut(shape) { shapes.size.also { shapes += shape } }
    val blocks = filter { it.subject is ChangeSubject.Block }.sortedBy { it.seq.raw }
    val worlds = blocks.map { it.at.world }.distinct()
    return blocks.groupBy { (val at) -> Triple(at.world, at.x shr TILE_SHIFT, at.z shr TILE_SHIFT) }
        .entries.sortedWith(compareBy({ worlds.indexOf(it.key.first) }, { it.key.second }, { it.key.third }))
        .map { [tile, changes] ->
            val reader = readers.open(tile.first, tile.second, tile.third, shapes)
            for ((val seq, val action, val at, val subject) in changes) {
                (val before, val after) = subject as ChangeSubject.Block
                reader.row(
                    seq = seq.raw,
                    cell = at.let { packInTile(it.x, it.y, it.z) },
                    before = slotOf(before),
                    after = slotOf(after),
                    marks = TileReader.PICKED or if (action == ActionKind.BLOCK_CLICK) TileReader.CLICK else 0,
                )
            }
            reader.done()
        }
}
