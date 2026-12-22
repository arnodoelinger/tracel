package com.tracel.engine.log

import com.tracel.model.world.ActionKind
import com.tracel.model.world.ChangeSubject
import com.tracel.model.world.TILE_SHIFT
import com.tracel.model.world.WorldChange
import com.tracel.model.world.WorldId
import com.tracel.model.world.block.BlockShape
import com.tracel.model.world.packInTile

/**
 * The block changes of one tile as columns, ascending in sequence.
 */
public class TileRows(
    public val world: WorldId,
    public val tileX: Int,
    public val tileZ: Int,
    public val size: Int,
    public val seqs: LongArray,
    public val cells: IntArray,
    public val befores: IntArray,
    public val afters: IntArray,
    public val marks: ByteArray,
    public val shapes: List<BlockShape>,
) {
    companion {
        public const val PICKED: Int = 1
        public const val BY_WORLD: Int = 2
        public const val CLICK: Int = 4

        public fun of(changes: List<WorldChange>): List<TileRows> {
            val slots = HashMap<BlockShape, Int>()
            val shapes = ArrayList<BlockShape>()
            fun slotOf(shape: BlockShape) = slots.getOrPut(shape) { shapes.size.also { shapes += shape } }
            val blocks = changes.filter { it.subject is ChangeSubject.Block }.sortedBy { it.seq.raw }
            val worlds = blocks.map { it.at.world }.distinct()
            return blocks.groupBy { (val at) -> Triple(at.world, at.x shr TILE_SHIFT, at.z shr TILE_SHIFT) }
                .entries.sortedWith(compareBy({ worlds.indexOf(it.key.first) }, { it.key.second }, { it.key.third }))
                .map { [tile, rows] ->
                    val subjects = rows.map { it.subject as ChangeSubject.Block }
                    TileRows(
                        world = tile.first,
                        tileX = tile.second,
                        tileZ = tile.third,
                        size = rows.size,
                        seqs = LongArray(rows.size) { rows[it].seq.raw },
                        cells = IntArray(rows.size) { i -> rows[i].at.let { packInTile(it.x, it.y, it.z) } },
                        befores = IntArray(rows.size) { slotOf(subjects[it].before) },
                        afters = IntArray(rows.size) { slotOf(subjects[it].after) },
                        marks = ByteArray(rows.size) { (if (rows[it].action == ActionKind.BLOCK_CLICK) PICKED or CLICK else PICKED).toByte() },
                        shapes = shapes,
                    )
                }
        }
    }
}
