package com.tracel.platform.common.shadow.genesis;

import com.tracel.platform.common.server.classes.ServerClass;
import com.tracel.platform.common.shadow.chunk.ChunkAt;
import com.tracel.platform.common.shadow.chunk.Reach;
import com.tracel.platform.common.rollback.world.LiveWorld;
import com.tracel.engine.model.world.block.BlockShape;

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
    private final List<Object> statuses = new ArrayList<>();
    private final List<Object> steps = new ArrayList<>();
    private final Method radiusOf;
    private final Method accumulated;
    private final Method dependencySize;
    private final Method apply;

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
        Method parent = status.getMethod("getParent");
        // What every version does on the way differs; an empty chunk is its own parent
        for (Object at = status.getField("FEATURES").get(null); Reach.call(parent, at) != at; at = Reach.call(parent, at)) {
            statuses.addFirst(at);
            steps.addFirst(Reach.call(stepTo, generation, at));
        }
        initializer = Class.forName("net.minecraft.util.StaticCache2D$Initializer");
        radiusOf = step.getMethod("getAccumulatedRadiusOf", status);
        accumulated = step.getMethod("accumulatedDependencies");
        dependencySize = Class.forName("net.minecraft.world.level.chunk.status.ChunkDependencies").getMethod("size");
        apply = step.getMethod("apply", genContext, cache, access);

        chunkSource = level.getMethod("getChunkSource");
        chunkMap = Reach.open(ServerClass.CHUNK_SOURCE.load(), "chunkMap");
        context = Reach.open(ServerClass.CHUNK_MAP.load(), "worldGenContext");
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

    public Maker makerFor(LiveWorld world) {
        return new Maker(world.getLevel());
    }

    /**
     * The block of {@code chunk} in this {@code state} with what is kept at it,
     * {@code null} if that is nothing.
     */
    public BlockShape tile(Object chunk, LiveWorld world, int x, int y, int z, Object state) {
        Object entity = Reach.call(entityAt, chunk, Reach.make(blockPos, x, y, z));
        return entity == null ? null : world.shapeOf(x, y, z, state, entity);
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
