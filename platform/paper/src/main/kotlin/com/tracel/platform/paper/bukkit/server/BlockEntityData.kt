package com.tracel.platform.paper.bukkit.server

import com.tracel.annotations.Unstable
import com.tracel.platform.common.server.classes.ServerClass
import com.tracel.platform.common.server.classes.ServerMethod
import org.bukkit.block.Block
import java.lang.reflect.Method

/**
 * What a block entity would save, without its place.
 */
@Unstable
internal object BlockEntityData {
    private const val MOST_BYTES = 4_096

    private val handles: Handles? by lazy {
        runCatching {
            Handles(
                level = ServerClass.CRAFT_WORLD.load().getMethod(ServerMethod.GET_HANDLE.id),
                position = ServerClass.CRAFT_BLOCK.load().getMethod(ServerMethod.GET_POSITION.id),
                find = ServerClass.LEVEL.load().getMethod(ServerMethod.GET_BLOCK_ENTITY.id, ServerClass.BLOCK_POS.load()),
                registries = ServerClass.LEVEL.load().getMethod(ServerMethod.REGISTRY_ACCESS.id),
                save = ServerClass.BLOCK_ENTITY.load().methods.first {
                    it.name == ServerMethod.SAVE_WITHOUT_METADATA.id && it.returnType == ServerClass.COMPOUND_TAG.load()
                },
                size = ServerClass.COMPOUND_TAG.load().getMethod(ServerMethod.SIZE_IN_BYTES.id),
            )
        }.getOrNull()
    }

    /**
     * Equal for two block entities that hold the same; `null` when there is none,
     * it holds a lot or this server will not say.
     */
    fun of(block: Block): Any? {
        val handles = handles ?: return null
        return runCatching {
            val level = handles.level.invoke(block.world)
            val entity = handles.find.invoke(level, handles.position.invoke(block)) ?: return null
            handles.save.invoke(entity, handles.registries.invoke(level)).takeIf { handles.size.invoke(it) as Int <= MOST_BYTES }
        }.getOrNull()
    }

    private class Handles(
        val level: Method,
        val position: Method,
        val find: Method,
        val registries: Method,
        val save: Method,
        val size: Method,
    )
}
