package com.tracel.platform.common.rollback.block

/**
 * The six blocks that touch this one.
 */
internal inline fun eachAround(x: Int, y: Int, z: Int, visit: (x: Int, y: Int, z: Int) -> Unit) {
    visit(x, y + 1, z)
    visit(x, y - 1, z)
    visit(x, y, z - 1)
    visit(x, y, z + 1)
    visit(x + 1, y, z)
    visit(x - 1, y, z)
}
