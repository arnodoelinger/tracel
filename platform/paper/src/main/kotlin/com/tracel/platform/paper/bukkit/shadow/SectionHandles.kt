package com.tracel.platform.paper.bukkit.shadow

import com.tracel.platform.paper.bukkit.server.ServerClass
import org.bukkit.World
import org.bukkit.block.data.BlockData
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * Loaded chunk's sections.
 */
@Suppress("UNCHECKED_CAST")
internal class SectionHandles private constructor(
    private val worldHandle: Method,
    private val chunkIfLoaded: Method,
    private val sections: Method,
    private val minSectionY: Method,
    private val states: Method,
    private val data: Field,
    private val storage: Method,
    private val palette: Method,
    private val raw: Method,
    private val bits: Method,
    private val valueFor: Method,
    private val block: Method,
    private val createData: Method,
) {
    private val blocks = ConcurrentHashMap<Any, Any>()
    private val names = ConcurrentHashMap<Any, String>()

    fun chunk(world: World, x: Int, z: Int): Any? = chunkIfLoaded.invoke(worldHandle.invoke(world), x, z)

    fun sections(chunk: Any): Array<Any?> = sections.invoke(chunk) as Array<Any?>

    fun minSectionY(chunk: Any): Int = minSectionY.invoke(chunk) as Int

    fun data(section: Any): Any = data.get(states.invoke(section))

    fun storage(data: Any): Any = storage.invoke(data)

    fun palette(data: Any): Any = palette.invoke(data)

    fun raw(storage: Any): LongArray = raw.invoke(storage) as LongArray

    fun bits(storage: Any): Int = bits.invoke(storage) as Int

    fun state(palette: Any, id: Int): Any = valueFor.invoke(palette, id)

    fun block(state: Any): Any = blocks.computeIfAbsent(state) { block.invoke(it) }

    fun name(state: Any): String = names.computeIfAbsent(state) { (createData.invoke(null, it) as BlockData).asString }

    companion {
        fun load(): Result<SectionHandles> = runCatching {
            val craftWorld = ServerClass.CRAFT_WORLD.load()
            val level = ServerClass.SERVER_LEVEL.load()
            val access = ServerClass.CHUNK_ACCESS.load()
            val section = ServerClass.SECTION.load()
            val container = Class.forName("net.minecraft.world.level.chunk.PalettedContainer")
            val data = Class.forName($$"net.minecraft.world.level.chunk.PalettedContainer$Data")
            val storage = Class.forName("net.minecraft.util.BitStorage")
            val palette = Class.forName("net.minecraft.world.level.chunk.Palette")
            val state = ServerClass.STATE_BASE.load()
            SectionHandles(
                worldHandle = craftWorld.getMethod("getHandle"),
                chunkIfLoaded = level.getMethod("getChunkIfLoaded", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType),
                sections = access.getMethod("getSections"),
                minSectionY = access.getMethod("getMinSectionY"),
                states = section.getMethod("getStates"),
                data = container.getField("data"),
                storage = data.getMethod("storage"),
                palette = data.getMethod("palette"),
                raw = storage.getMethod("getRaw"),
                bits = storage.getMethod("getBits"),
                valueFor = palette.getMethod("valueFor", Int::class.javaPrimitiveType),
                block = state.getMethod("getBlock"),
                createData = ServerClass.CRAFT_DATA.load().getMethod("createData", ServerClass.BLOCK_STATE.load()),
            )
        }
    }
}
