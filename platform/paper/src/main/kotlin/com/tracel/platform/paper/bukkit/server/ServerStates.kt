package com.tracel.platform.paper.bukkit.server

import com.tracel.annotations.Unstable
import com.tracel.platform.common.server.classes.ServerClass
import com.tracel.platform.common.server.classes.ServerMethod
import org.bukkit.World
import org.bukkit.block.BlockState
import org.bukkit.block.data.BlockData

/**
 * Worlds and block states as the server itself has them.
 */
@Unstable
internal object ServerStates {
    private val level = ServerClass.CRAFT_WORLD.load().getMethod(ServerMethod.GET_HANDLE.id)
    private val state = ServerClass.CRAFT_DATA.load().getMethod(ServerMethod.GET_STATE.id)
    private val text = ServerClass.BLOCK_STATE_PARSER.load()
        .getMethod(ServerMethod.SERIALIZE.id, ServerClass.BLOCK_STATE.load())

    private val position = ServerClass.BLOCK_POS.load().getConstructor(Int::class.java, Int::class.java, Int::class.java)
    private val tile = Class.forName("org.bukkit.craftbukkit.block.CraftBlockStates").getMethod(
        "getBlockState",
        World::class.java,
        ServerClass.BLOCK_POS.load(),
        ServerClass.BLOCK_STATE.load(),
        ServerClass.BLOCK_ENTITY.load(),
    )

    fun levelOf(world: World): Any = level.invoke(world)
    fun of(data: BlockData): Any = state.invoke(data)

    /**
     * The block of the server in this [state] with [entity] in it, which need not be in [world].
     */
    fun tileOf(world: World, x: Int, y: Int, z: Int, state: Any, entity: Any): BlockState =
        tile.invoke(null, world, position.newInstance(x, y, z), state, entity) as BlockState

    fun textOf(state: Any): String = text.invoke(null, state) as String
}
