package com.tracel.platform.paper.bukkit.server

import com.tracel.annotations.Unstable
import com.tracel.platform.common.server.classes.ServerClass
import com.tracel.platform.common.server.classes.ServerMethod
import org.bukkit.block.Block

/**
 * Which blocks hurt, as mobs know it when they look for a way.
 */
@Unstable
internal object BlockDangers {
    private val HURTS = setOf("LAVA", "FIRE", "DAMAGING", "DAMAGE_CAUTIOUS", "POWDER_SNOW")
    private val level = ServerClass.CRAFT_WORLD.load().getMethod(ServerMethod.GET_HANDLE.id)
    private val at = ServerClass.BLOCK_POS.load().getConstructor(Int::class.java, Int::class.java, Int::class.java)
    private val kind = ServerClass.WAY_FINDER.load()
        .getDeclaredMethod(ServerMethod.GET_PATH_TYPE_FROM_STATE.id, ServerClass.BLOCK_GETTER.load(), ServerClass.BLOCK_POS.load())
        .apply { isAccessible = true }

    fun hurts(block: Block): Boolean {
        val way = kind.invoke(null, level.invoke(block.world), at.newInstance(block.x, block.y, block.z))
        return (way as Enum<*>).name in HURTS
    }
}
