package com.tracel.platform.paper.bukkit.shadow.origin;

import com.tracel.engine.model.rollback.PackedBlocks;
import com.tracel.engine.model.rollback.StructureStep;
import com.tracel.engine.model.world.BlockPos;
import com.tracel.engine.model.world.LookupRegion;
import com.tracel.engine.model.world.block.BlockDataKey;
import com.tracel.engine.model.world.block.BlockShape;
import com.tracel.engine.rollback.origin.OriginTile;
import com.tracel.platform.paper.bukkit.shadow.chunk.AreaChunks;
import com.tracel.platform.paper.bukkit.shadow.chunk.Cells;
import com.tracel.platform.paper.bukkit.shadow.chunk.SectionHandles;
import com.tracel.platform.paper.bukkit.shadow.chunk.SectionShadow;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps a rollback from cutting trees in half along the edge of its region.
 *
 * <p>A tree that grew since and reaches into the region goes as a whole, also what is outside.
 * One the world was made with comes back as a whole. Everything else outside stays as it is.
 */
final class WholeTrees {
    private static final BlockShape AIR = plain("minecraft:air");
    private static final BlockShape GRASS = plain("minecraft:grass_block[snowy=false]");
    private static final String DIRT = "minecraft:dirt";
    private static final int DEEP = 12;

    private final LookupRegion region;
    private final Grove then;
    private final Grove now;

    // Of those now, and of those then
    private final Set<Grove.Tree> felled = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Grove.Tree> returning = Collections.newSetFromMap(new IdentityHashMap<>());

    // Outside the region: places that differ from how they were made, and those of them that end up empty
    private final Set<Long> met = new HashSet<>();
    private final Set<Long> cleared = new HashSet<>();

    // By chunk
    private final Map<Long, List<StructureStep.SetBlock>> more = new HashMap<>();

    private enum Fate { AS_MADE, AIR, STAYS }

    WholeTrees(LookupRegion region, Grove then, Grove now) {
        this.region = region;
        this.then = then;
        this.now = now;
    }

    /**
     * {@code tiles}, which may go a chunk past the region, with only what its trees need left out there.
     */
    List<OriginTile> of(Collection<OriginTile> tiles) {
        for (Grove.Tree tree : now.apart(this::isInside)) if (tree.isInside() && tree.isWild()) felled.add(tree);
        for (Grove.Tree tree : then.apart(this::isInside)) if (tree.isInside() || stillStands(tree)) returning.add(tree);

        List<PackedBlocks> kept = new ArrayList<>(tiles.size());
        for (OriginTile tile : tiles) kept.add(trimmed(tile.getBlocks()));
        clearLeftovers();
        coverBareGround();

        List<OriginTile> whole = new ArrayList<>(tiles.size());
        int next = 0;
        for (OriginTile tile : tiles) {
            PackedBlocks blocks = kept.get(next++);
            int x = blocks.getTileX();
            int z = blocks.getTileZ();
            blocks = joined(blocks, more.getOrDefault(AreaChunks.key(x, z), List.of()));
            if (!blocks.isEmpty() || covers(x, z)) whole.add(new OriginTile(blocks, tile.getFull()));
        }
        return whole;
    }

    /**
     * The trees of a chunk, as far as they matter to the edge of {@code region}.
     */
    static Grove groveOf(LookupRegion region, long chunk, int minSectionY, List<SectionShadow> sections, SectionHandles handles) {
        Grove grove = new Grove();
        Map<Object, Boolean> isPart = new IdentityHashMap<>();
        SectionShadow.Reader below = null;
        for (int i = 0; i < sections.size(); i++) {
            SectionShadow.Reader section = sections.get(i) == null ? null : sections.get(i).reader(handles);
            for (int index = 0; section != null && index < SectionShadow.CELLS; index++) {
                Object state = section.state(index);
                if (!isPart.computeIfAbsent(state, it -> TreeStates.isPartOfTree(handles.name(it)))) continue;
                int cell = Cells.bottomOf(minSectionY + i) | index;
                int x = Cells.xOf(AreaChunks.xOf(chunk), cell);
                int y = Cells.yOf(cell);
                int z = Cells.zOf(AreaChunks.zOf(chunk), cell);
                if (!isDeep(region, x, y, z)) grove.put(Grove.key(x, y, z), handles.name(state), under(section, below, index, handles));
            }
            below = section;
        }
        return grove;
    }

    // What of it is in the region or belongs to a tree that comes or goes
    private PackedBlocks trimmed(PackedBlocks blocks) {
        BitSet kept = new BitSet(blocks.getSize());
        List<StructureStep.SetBlock> emptied = new ArrayList<>();
        for (int i = 0; i < blocks.getSize(); i++) {
            long at = Grove.key(blocks.x(i), blocks.y(i), blocks.z(i));
            if (isInside(at)) {
                kept.set(i);
                continue;
            }
            met.add(at);
            Fate fate = fateOf(at);
            if (fate == Fate.AS_MADE) kept.set(i);
            if (fate == Fate.AIR) emptied.add(step(at, AIR, blocks.expected(i)));
            if (fate == Fate.AIR || fate == Fate.AS_MADE && blocks.target(i).equals(AIR)) cleared.add(at);
        }
        return joined(blocks.pick(kept), emptied);
    }

    // Leaves and logs that were made here as well, but whose tree does not come back
    private void clearLeftovers() {
        for (Grove.Tree tree : felled) for (long at : tree.cells()) {
            if (met.contains(at) || isInside(at) || fateOf(at) != Fate.AIR) continue;
            String state = now.stateAt(at);
            if (!TreeStates.isPlaced(state)) add(at, AIR, plain(state));
        }
    }

    // Grass does not grow under a trunk, so there is dirt where one stood
    private void coverBareGround() {
        for (Grove.Tree tree : felled) for (long at : tree.cells()) {
            if (!now.isTrunk(at)) continue;
            boolean isGone = cleared.contains(at) || !met.contains(at) && fateOf(at) == Fate.AIR;
            long ground = at - Grove.UP;
            if (!isGone || met.contains(ground) || isInside(ground) || !DIRT.equals(now.groundAt(ground))) continue;
            add(ground, GRASS, plain(DIRT));
        }
    }

    private Fate fateOf(long at) {
        Grove.Tree made = then.treeAt(at);
        Grove.Tree stands = now.treeAt(at);
        boolean goes = felled.contains(stands);
        if (made == null && stands == null) return besideTree(at);
        if (made == null) return goes ? Fate.AS_MADE : Fate.STAYS;
        if (made.isInside()) {
            boolean hasRoom = stands == null || goes || then.isTrunk(at) && !now.isTrunk(at);
            return hasRoom ? Fate.AS_MADE : Fate.STAYS;
        }
        if (!goes) return Fate.STAYS;
        return returning.contains(made) ? Fate.AS_MADE : Fate.AIR;
    }

    // The ground under a tree and the snow on top change with it
    private Fate besideTree(long at) {
        long above = at + Grove.UP;
        if (then.isTrunk(above) && !returning.contains(then.treeAt(above))) return Fate.STAYS;
        return comesOrGoes(at - Grove.UP) || comesOrGoes(above) ? Fate.AS_MADE : Fate.STAYS;
    }

    private boolean comesOrGoes(long at) {
        Grove.Tree made = then.treeAt(at);
        return made != null && made.isInside() || felled.contains(now.treeAt(at));
    }

    private boolean stillStands(Grove.Tree tree) {
        for (long at : tree.cells()) if (then.isTrunk(at) && !now.isTrunk(at)) return false;
        return true;
    }

    private void add(long at, BlockShape target, BlockShape expected) {
        long chunk = AreaChunks.key(Grove.xOf(at) >> 4, Grove.zOf(at) >> 4);
        more.computeIfAbsent(chunk, it -> new ArrayList<>()).add(step(at, target, expected));
    }

    private StructureStep.SetBlock step(long at, BlockShape target, BlockShape expected) {
        BlockPos place = new BlockPos(region.getWorld(), Grove.xOf(at), Grove.yOf(at), Grove.zOf(at));
        return new StructureStep.SetBlock(place, target, expected);
    }

    private static BlockShape plain(String state) {
        return new BlockShape(new BlockDataKey(state), null);
    }

    private static PackedBlocks joined(PackedBlocks blocks, List<StructureStep.SetBlock> steps) {
        return steps.isEmpty() ? blocks : blocks.with(PackedBlocks.of(steps));
    }

    private boolean isInside(long at) {
        return region.containsBlock(Grove.xOf(at), Grove.yOf(at), Grove.zOf(at));
    }

    private boolean covers(int tileX, int tileZ) {
        return tileX >= region.getMinTileX() && tileX <= region.getMaxTileX()
                && tileZ >= region.getMinTileZ() && tileZ <= region.getMaxTileZ();
    }

    // So far in that no tree there gets to the edge
    private static boolean isDeep(LookupRegion region, int x, int y, int z) {
        return region.containsBlock(x, y - DEEP, z) && region.containsBlock(x, y + DEEP, z)
                && region.containsBlock(x - DEEP, y, z - DEEP) && region.containsBlock(x + DEEP, y, z - DEEP)
                && region.containsBlock(x - DEEP, y, z + DEEP) && region.containsBlock(x + DEEP, y, z + DEEP);
    }

    private static String under(SectionShadow.Reader section, SectionShadow.Reader below, int index, SectionHandles handles) {
        int under = index - SectionShadow.LAYER;
        if (under >= 0) return handles.name(section.state(under));
        return below == null ? null : handles.name(below.state(under + SectionShadow.CELLS));
    }
}
