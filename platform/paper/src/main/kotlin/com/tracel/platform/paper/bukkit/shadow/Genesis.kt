package com.tracel.platform.paper.bukkit.shadow

import com.tracel.annotations.Unstable
import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.bukkit.server.ServerClass
import com.tracel.platform.paper.util.runtime.Tried
import org.bukkit.World
import java.lang.classfile.ClassFile
import java.lang.constant.ClassDesc
import java.lang.constant.ConstantDescs.CD_int
import java.lang.constant.ConstantDescs.CD_void
import java.lang.constant.MethodTypeDesc
import java.lang.invoke.MethodHandles
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.CompletableFuture

/**
 * A chunk as the world generated it, made again without touching the world.
 */
@Unstable
internal class Genesis private constructor(
    private val worldHandle: Method,
    private val chunkSource: Method,
    private val chunkMap: Field,
    private val context: Field,
    private val pyramid: Any,
    private val stepTo: Method,
    private val statuses: List<Any>,
    private val radiusOf: Method,
    private val accumulated: Method,
    private val dependencySize: Method,
    private val apply: Method,
    private val chunkPos: Constructor<*>,
    private val protoChunk: Constructor<*>,
    private val emptyUpgrade: Any,
    private val paletteFactory: Method,
    private val cacheCreate: Method,
    private val initializer: Class<*>,
    private val holder: Constructor<*>,
) {
    /**
     * The chunks [minX]..[maxX] by [minZ]..[maxZ] of [world] as generation leaves them, by chunk key.
     *
     * Any thread but a region's, because it takes a while.
     */
    fun area(world: World, minX: Int, minZ: Int, maxX: Int, maxZ: Int): Map<Long, Any> {
        val level = worldHandle.invoke(world)
        val ctx = context.get(chunkMap.get(chunkSource.invoke(level)))
        val steps = statuses.map { stepTo.invoke(pyramid, it) }

        // How far around the area each status must reach: features of the neighbors write into it too
        val need = IntArray(steps.size)
        need[steps.lastIndex] = 1
        for (i in steps.indices.reversed()) for (j in 0 until i) {
            need[j] = maxOf(need[j], need[i] + radiusOf.invoke(steps[i], statuses[j]) as Int)
        }
        val margin = steps.maxOf { dependencySize.invoke(accumulated.invoke(it)) as Int }
        val reach = need[0] + margin

        val factory = paletteFactory.invoke(level)
        val chunks = HashMap<Long, Any>()
        val holders = HashMap<Long, Any>()
        for (cx in minX - reach..maxX + reach) for (cz in minZ - reach..maxZ + reach) {
            val pos = chunkPos.newInstance(cx, cz)
            val chunk = protoChunk.newInstance(pos, emptyUpgrade, level, factory, null)
            chunks[key(cx, cz)] = chunk
            holders[key(cx, cz)] = holder.newInstance(pos, chunk)
        }
        val lookup = Proxy.newProxyInstance(initializer.classLoader, arrayOf(initializer)) { _, method, args ->
            if (method.name == "get") holders[key(args[0] as Int, args[1] as Int)] else null
        }
        for (i in steps.indices) {
            val step = steps[i]
            val radius = dependencySize.invoke(accumulated.invoke(step)) as Int
            for (cx in minX - need[i]..maxX + need[i]) for (cz in minZ - need[i]..maxZ + need[i]) {
                val cache = cacheCreate.invoke(null, cx, cz, radius, lookup)
                (apply.invoke(step, ctx, cache, chunks.getValue(key(cx, cz))) as CompletableFuture<*>).join()
            }
        }
        val out = HashMap<Long, Any>()
        for (cx in minX..maxX) for (cz in minZ..maxZ) out[key(cx, cz)] = chunks.getValue(key(cx, cz))
        return out
    }

    fun key(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)

    companion {
        // In order
        private val GENERATION_STEPS = listOf(
            "STRUCTURE_STARTS",
            "STRUCTURE_REFERENCES",
            "NOISE_BIOMES",
            "BIOMES",
            "TERRAIN",
            "FEATURES",
        )

        private const val HOLDER = "net.minecraft.server.level.GenerationChunkHolder"
        private const val MADE = "net.minecraft.server.level.TracelGenesisHolder"

        fun load(): Result<Genesis> = runCatching {
            val holderBase = Class.forName(HOLDER)
            val statusClass = Class.forName("net.minecraft.world.level.chunk.status.ChunkStatus")
            val stepClass = Class.forName("net.minecraft.world.level.chunk.status.ChunkStep")
            val pyramidClass = Class.forName("net.minecraft.world.level.chunk.status.ChunkPyramid")
            val contextClass = Class.forName("net.minecraft.world.level.chunk.status.WorldGenContext")
            val cacheClass = Class.forName("net.minecraft.util.StaticCache2D")
            val initializer = Class.forName($$"net.minecraft.util.StaticCache2D$Initializer")
            val dependencies = Class.forName("net.minecraft.world.level.chunk.status.ChunkDependencies")
            val posClass = Class.forName("net.minecraft.world.level.ChunkPos")
            val accessClass = ServerClass.CHUNK_ACCESS.load()
            val proto = Class.forName("net.minecraft.world.level.chunk.ProtoChunk")
            val upgrade = Class.forName("net.minecraft.world.level.chunk.UpgradeData")
            val heights = Class.forName("net.minecraft.world.level.LevelHeightAccessor")
            val factory = Class.forName("net.minecraft.world.level.chunk.PalettedContainerFactory")
            val blending = Class.forName("net.minecraft.world.level.levelgen.blending.BlendingData")
            val level = ServerClass.SERVER_LEVEL.load()
            val made = define(holderBase, posClass, accessClass, statusClass)
            Genesis(
                worldHandle = ServerClass.CRAFT_WORLD.load().getMethod("getHandle"),
                chunkSource = level.getMethod("getChunkSource"),
                chunkMap = ServerClass.CHUNK_SOURCE.load().getField("chunkMap"),
                context = ServerClass.CHUNK_MAP.load().getField("worldGenContext"),
                pyramid = pyramidClass.getField("GENERATION_PYRAMID").get(null),
                stepTo = pyramidClass.getMethod("getStepTo", statusClass),
                statuses = GENERATION_STEPS.mapNotNull { name ->
                    runCatching { statusClass.getField(name) }.getOrNull()?.get(null)
                },
                radiusOf = stepClass.getMethod("getAccumulatedRadiusOf", statusClass),
                accumulated = stepClass.getMethod("accumulatedDependencies"),
                dependencySize = dependencies.getMethod("size"),
                apply = stepClass.getMethod("apply", contextClass, cacheClass, accessClass),
                chunkPos = posClass.getConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType),
                protoChunk = proto.getConstructor(posClass, upgrade, heights, factory, blending),
                emptyUpgrade = upgrade.getField("EMPTY").get(null),
                paletteFactory = level.getMethod("palettedContainerFactory"),
                cacheCreate = cacheClass.getMethod(
                    "create", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, initializer,
                ),
                initializer = initializer,
                holder = made.getConstructor(posClass, accessClass),
            )
        }

        private fun define(base: Class<*>, pos: Class<*>, access: Class<*>, status: Class<*>): Class<*> {
            runCatching { return Class.forName(MADE, true, base.classLoader) }.orLog(Tried.SERVER)
            val self = ClassDesc.of(MADE)
            val baseDesc = ClassDesc.of(base.name)
            val posDesc = ClassDesc.of(pos.name)
            val chunkDesc = ClassDesc.of(access.name)
            val statusDesc = ClassDesc.of(status.name)
            val bytes = ClassFile.of().build(self) { cb ->
                cb.withFlags(ClassFile.ACC_PUBLIC or ClassFile.ACC_FINAL)
                cb.withSuperclass(baseDesc)
                cb.withField("chunk", chunkDesc, ClassFile.ACC_PRIVATE or ClassFile.ACC_FINAL)
                cb.withMethodBody("<init>", MethodTypeDesc.of(CD_void, posDesc, chunkDesc), ClassFile.ACC_PUBLIC) { c ->
                    c.aload(0).aload(1).invokespecial(baseDesc, "<init>", MethodTypeDesc.of(CD_void, posDesc))
                    c.aload(0).aload(2).putfield(self, "chunk", chunkDesc).return_()
                }
                for (name in listOf("getChunkIfPresentUnchecked", "getChunkIfPresent")) {
                    cb.withMethodBody(name, MethodTypeDesc.of(chunkDesc, statusDesc), ClassFile.ACC_PUBLIC) { c ->
                        c.aload(0).getfield(self, "chunk", chunkDesc).areturn()
                    }
                }
                // Moonrise answers this from a holder of its own, which this one has none of
                cb.withMethodBody("getLatestChunk", MethodTypeDesc.of(chunkDesc), ClassFile.ACC_PUBLIC) { c ->
                    c.aload(0).getfield(self, "chunk", chunkDesc).areturn()
                }
                for (name in listOf("getTicketLevel", "getQueueLevel")) {
                    cb.withMethodBody(name, MethodTypeDesc.of(CD_int), ClassFile.ACC_PUBLIC) { c -> c.iconst_0().ireturn() }
                }
                cb.withMethodBody(
                    "addSaveDependency",
                    MethodTypeDesc.of(CD_void, ClassDesc.of(CompletableFuture::class.java.name)),
                    ClassFile.ACC_PROTECTED,
                ) { c -> c.return_() }
            }
            return MethodHandles.privateLookupIn(base, MethodHandles.lookup()).defineClass(bytes)
        }
    }
}
