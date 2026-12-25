package com.tracel.platform.common.shadow.origin;

import com.tracel.engine.model.rollback.PackedBlocks;
import com.tracel.engine.model.world.BlockPos;
import com.tracel.engine.model.world.LookupRegion;
import com.tracel.engine.model.world.WorldId;
import com.tracel.engine.model.world.block.BlockDataKey;
import com.tracel.engine.model.world.block.BlockShape;
import com.tracel.engine.rollback.origin.OriginTile;
import com.tracel.platform.common.rollback.items.Slots;
import com.tracel.platform.common.rollback.items.SlotsKt;
import com.tracel.platform.common.rollback.world.LiveBlock;
import com.tracel.platform.common.shadow.chunk.AreaChunks;
import com.tracel.platform.common.shadow.chunk.Cells;
import com.tracel.platform.common.shadow.chunk.SectionHandles;
import com.tracel.platform.common.shadow.chunk.SectionShadow;
import com.tracel.platform.common.shadow.genesis.Genesis;
import com.tracel.platform.common.rollback.world.LiveWorld;
import com.tracel.platform.common.rollback.world.LiveWorldKt;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Collects what a chunk holds that it was not made with, from the lowest block up.
 */
final class OriginChunk implements SectionShadow.Changed {
    private final SectionHandles handles;
    private final Genesis genesis;
    private final LiveWorld world;
    private final WorldId id;
    private final LookupRegion region;
    private final int chunkX;
    private final int chunkZ;
    private final Object made;

    // Each shape once: blocks have its number
    private final List<BlockShape> shapes = new ArrayList<>();
    private final Map<Object, Integer> slots = new HashMap<>();
    private final Set<BlockPos> full = new HashSet<>();

    private int[] cells = new int[256];
    private int[] targets = new int[256];
    private int[] expecteds = new int[256];
    private int count;

    OriginChunk(SectionHandles handles, Genesis genesis, LiveWorld world, LookupRegion region, long chunk, Object made) {
        this.handles = handles;
        this.genesis = genesis;
        this.world = world;
        id = LiveWorldKt.idOf(world);
        this.region = region;
        this.made = made;
        chunkX = AreaChunks.xOf(chunk);
        chunkZ = AreaChunks.zOf(chunk);
    }

    OriginTile tile() {
        return new OriginTile(
                new PackedBlocks(
                        id,
                        chunkX,
                        chunkZ,
                        shapes,
                        Arrays.copyOf(cells, count),
                        Arrays.copyOf(targets, count),
                        Arrays.copyOf(expecteds, count),
                        0,
                        count
                ),
                full
        );
    }

    @Override
    public void at(int cell, Object was, Object now) {
        if (isSameKind(was, now)) return;
        int x = Cells.xOf(chunkX, cell);
        int y = Cells.yOf(cell);
        int z = Cells.zOf(chunkZ, cell);
        boolean isOutside = region != null && !region.containsBlock(x, y, z);
        if (isOutside && !TreeStates.mayTurn(handles.name(now), handles.name(was))) return;

        LiveBlock block = world.blockAt(x, y, z);
        boolean mayHoldMore = block.getHasTile();
        if (mayHoldMore && holdsItems(block)) {
            if (!isOutside) full.add(new BlockPos(id, x, y, z));
            return;
        }
        BlockShape tile = genesis.tile(made, world, x, y, z, was);
        int target = tile == null ? slotOfState(was) : slotOf(tile);
        int expected = mayHoldMore ? slotOf(block.getShape()) : slotOfState(now);
        add(cell, target, expected);
    }

    private void add(int cell, int target, int expected) {
        if (count == cells.length) {
            cells = Arrays.copyOf(cells, count * 2);
            targets = Arrays.copyOf(targets, count * 2);
            expecteds = Arrays.copyOf(expecteds, count * 2);
        }
        cells[count] = cell;
        targets[count] = target;
        expecteds[count++] = expected;
    }

    private int slotOf(BlockShape shape) {
        return slotOf(shape, () -> shape);
    }

    private int slotOfState(Object state) {
        return slotOf(state, () -> new BlockShape(new BlockDataKey(handles.name(state)), null));
    }

    private int slotOf(Object key, Supplier<BlockShape> shape) {
        return slots.computeIfAbsent(key, it -> {
            shapes.add(shape.get());
            return shapes.size() - 1;
        });
    }

    private static boolean holdsItems(LiveBlock block) {
        Slots slots = block.getSlots();
        return slots != null && !SlotsKt.all(slots).isEmpty();
    }

    // The same block in another state is no change: water flows, leaves count their distance
    private boolean isSameKind(Object was, Object now) {
        return handles.block(was) == handles.block(now) || kindOf(was).equals(kindOf(now));
    }

    private String kindOf(Object state) {
        String name = handles.name(state);
        int properties = name.indexOf('[');
        if (properties >= 0) name = name.substring(0, properties);
        return switch (name) {
            case "minecraft:cave_air", "minecraft:void_air" -> "minecraft:air";
            case "minecraft:bubble_column" -> "minecraft:water";
            default -> name;
        };
    }
}
