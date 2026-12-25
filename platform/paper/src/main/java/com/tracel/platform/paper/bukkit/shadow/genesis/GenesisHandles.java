package com.tracel.platform.paper.bukkit.shadow.genesis;

import com.tracel.platform.paper.bukkit.server.ServerClass;
import com.tracel.platform.paper.bukkit.shadow.chunk.ChunkAt;
import com.tracel.platform.paper.bukkit.shadow.chunk.Reach;
import org.bukkit.World;
import org.bukkit.block.BlockState;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * The server's own generation, one step and one chunk at a time.
 */
public final class GenesisHandles {
    // In order, features last
    private static final String[] STEPS = {
            "STRUCTURE_STARTS",
            "STRUCTURE_REFERENCES",
            "NOISE_BIOMES",
            "BIOMES",
            "TERRAIN",
            "FEATURES",
    };

    private final List<Object> statuses = new ArrayList<>();
    private final List<Object> steps = new ArrayList<>();
    private final Method radiusOf;
    private final Method accumulated;
    private final Method dependencySize;
    private final Method apply;

    private final Method worldHandle;
    private final Method chunkSource;
    private final Field chunkMap;
    private final Field context;
    private final Method paletteFactory;

    private final Constructor<?> chunkPos;
    private final Constructor<?> protoChunk;
    private final Object emptyUpgrade;
    private final Constructor<?> holder;
    private final Class<?> initializer;
    private final Method cacheCreate;

    private final Constructor<?> blockPos;
    private final Method entityAt;
    private final Method stateOf;

    /**
     * Throws on a server that makes its chunks in another way.
     */
    GenesisHandles() throws ReflectiveOperationException {
        Class<?> status = Class.forName("net.minecraft.world.level.chunk.status.ChunkStatus");
        Class<?> step = Class.forName("net.minecraft.world.level.chunk.status.ChunkStep");
        Class<?> pyramid = Class.forName("net.minecraft.world.level.chunk.status.ChunkPyramid");
        Class<?> genContext = Class.forName("net.minecraft.world.level.chunk.status.WorldGenContext");
        Class<?> cache = Class.forName("net.minecraft.util.StaticCache2D");
        Class<?> proto = Class.forName("net.minecraft.world.level.chunk.ProtoChunk");
        Class<?> upgrade = Class.forName("net.minecraft.world.level.chunk.UpgradeData");
        Class<?> access = ServerClass.CHUNK_ACCESS.load();
        Class<?> pos = ServerClass.CHUNK_POS.load();
        Class<?> level = ServerClass.SERVER_LEVEL.load();
        Class<?> block = ServerClass.BLOCK_POS.load();

        Object generation = pyramid.getField("GENERATION_PYRAMID").get(null);
        Method stepTo = pyramid.getMethod("getStepTo", status);
        for (String name : STEPS) {
            Object found = statusNamed(status, name);
            if (found == null) continue;
            statuses.add(found);
            steps.add(Reach.call(stepTo, generation, found));
        }
        initializer = Class.forName("net.minecraft.util.StaticCache2D$Initializer");
        radiusOf = step.getMethod("getAccumulatedRadiusOf", status);
        accumulated = step.getMethod("accumulatedDependencies");
        dependencySize = Class.forName("net.minecraft.world.level.chunk.status.ChunkDependencies").getMethod("size");
        apply = step.getMethod("apply", genContext, cache, access);

        worldHandle = ServerClass.CRAFT_WORLD.load().getMethod("getHandle");
        chunkSource = level.getMethod("getChunkSource");
        chunkMap = ServerClass.CHUNK_SOURCE.load().getField("chunkMap");
        context = ServerClass.CHUNK_MAP.load().getField("worldGenContext");
        paletteFactory = level.getMethod("palettedContainerFactory");

        chunkPos = pos.getConstructor(int.class, int.class);
        protoChunk = GenesisClasses.chunk(proto.getConstructor(
                pos,
                upgrade,
                Class.forName("net.minecraft.world.level.LevelHeightAccessor"),
                Class.forName("net.minecraft.world.level.chunk.PalettedContainerFactory"),
                Class.forName("net.minecraft.world.level.levelgen.blending.BlendingData")
        ));
        emptyUpgrade = upgrade.getField("EMPTY").get(null);
        holder = GenesisClasses.holder(
                Class.forName("net.minecraft.server.level.GenerationChunkHolder"), pos, access, status);
        cacheCreate = cache.getMethod("create", int.class, int.class, int.class, initializer);

        blockPos = block.getConstructor(int.class, int.class, int.class);
        entityAt = proto.getMethod("getBlockEntity", block);
        stateOf = Class.forName("org.bukkit.craftbukkit.block.CraftBlockStates").getMethod(
                "getBlockState", World.class, block, ServerClass.BLOCK_STATE.load(), ServerClass.BLOCK_ENTITY.load());
    }

    /**
     * How many steps there are; the last one places features.
     */
    public int getSteps() {
        return steps.size();
    }

    /**
     * How many chunks around itself {@code step} looks at.
     */
    public int reach(int step) {
        return (int) Reach.call(dependencySize, Reach.call(accumulated, steps.get(step)));
    }

    /**
     * How far around a chunk {@code earlier} must be done before {@code step} may begin.
     */
    public int radius(int step, int earlier) {
        return (int) Reach.call(radiusOf, steps.get(step), statuses.get(earlier));
    }

    public Maker makerFor(World world) {
        return new Maker(Reach.call(worldHandle, world));
    }

    /**
     * What is kept at a block of {@code chunk} besides its {@code state},
     * {@code null} for nothing.
     */
    public BlockState tile(Object chunk, World world, int x, int y, int z, Object state) {
        Object pos = Reach.make(blockPos, x, y, z);
        Object entity = Reach.call(entityAt, chunk, pos);
        return entity == null ? null : (BlockState) Reach.call(stateOf, null, world, pos, state, entity);
    }

    private static Object statusNamed(Class<?> status, String name) throws IllegalAccessException {
        try {
            return status.getField(name).get(null);
        } catch (NoSuchFieldException missing) {
            return null;
        }
    }

    /**
     * Makes chunks of one world, none of which the world gets to see.
     */
    public final class Maker {
        private final Object level;
        private final Object factory;
        private final Object generation;

        private Maker(Object level) {
            this.level = level;
            factory = Reach.call(paletteFactory, level);
            generation = Reach.get(context, Reach.get(chunkMap, Reach.call(chunkSource, level)));
        }

        public Object empty(int x, int z) {
            return Reach.make(protoChunk, Reach.make(chunkPos, x, z), emptyUpgrade, level, factory, null);
        }

        public Object holder(int x, int z, Object chunk) {
            return Reach.make(holder, Reach.make(chunkPos, x, z), chunk);
        }

        /**
         * Takes {@code chunk} through {@code step}; {@code holders} gives
         * the {@link #holder} of each chunk around.
         */
        public void make(int step, int x, int z, Object chunk, ChunkAt holders) {
            Object around = Proxy.newProxyInstance(
                    initializer.getClassLoader(),
                    new Class<?>[]{initializer},
                    (_, method, arguments) ->
                            method.getName().equals("get") ? holders.at((int) arguments[0], (int) arguments[1]) : null
            );
            Object cache = Reach.call(cacheCreate, null, x, z, reach(step), around);
            ((CompletableFuture<?>) Reach.call(apply, steps.get(step), generation, cache, chunk)).join();
        }
    }
}
