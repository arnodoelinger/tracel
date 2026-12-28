package com.tracel.platform.common.rollback.paste;

import com.tracel.engine.model.rollback.PackedBlocks;
import com.tracel.platform.common.rollback.block.BlockTrait;
import com.tracel.platform.common.rollback.paste.bridge.*;
import com.tracel.platform.common.rollback.paste.chunk.ChunkCache;
import com.tracel.platform.common.rollback.paste.chunk.FireProbe;
import com.tracel.platform.common.rollback.paste.chunk.PasteChunk;
import com.tracel.platform.common.rollback.paste.chunk.SectionDraft;
import com.tracel.platform.common.rollback.paste.chunk.SectionPaste;
import com.tracel.platform.common.rollback.paste.finish.ChangeNotifier;
import com.tracel.platform.common.rollback.paste.finish.HeightmapSettler;
import com.tracel.platform.common.rollback.paste.finish.PasteFinisher;
import com.tracel.platform.common.rollback.paste.finish.PoiPaste;
import com.tracel.platform.common.rollback.paste.finish.RelightQueue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Writes block states straight into a chunk section.
 *
 * <p>The way of the game pays for a collision test, a pathfinding scan,
 * a light ticket and a chunk lookup on every block. A rollback is thousands of those.
 * This keeps the section palette, the four surface heightmaps and one client-dirty bit per chunk,
 * then relights the dirty chunks once.
 *
 * <p>No Minecraft type appears in this class's constant pool. The server classes are resolved when
 * a paste is opened, so unit tests can load it without a server. If the lookup fails, callers fall
 * back to the way of the game.
 */
public final class PalettePaste {
    private static final Logger LOG = Logger.getLogger(PalettePaste.class.getName());
    private static final ThreadLocal<PalettePaste> CURRENT = new ThreadLocal<>();
    private static final int DRAFT_LEAST = 128; // Fewer are written faster than a section is copied

    public final PasteWorld world;
    private final Object level;
    private final Fuse fuse = new Fuse();
    private final ChunkCache chunks;
    private final FireProbe fire;
    private final ChangeNotifier notifier;
    private final RelightQueue relight;
    private final PasteFinisher finisher;

    private final List<PasteChunk> dirty = new ArrayList<>();
    private final StateTraits traits;
    private final HeightmapSettler heightmaps;
    private final SectionPaste runs;
    private final PoiPaste villages;

    private byte capture; // 0 unknown, 1 capturing, -1 not. Read once per paste

    public Object lastRead;

    public int written;

    /**
     * Result of {@link #placeFast}.
     */
    public enum Fast {
        /**
         * Block is already in the target state (or matches target air);
         * no write needed.
         */
        UNCHANGED,

        /**
         * Target state was written into the section palette.
         */
        WRITTEN,

        /**
         * Paste cannot handle this cell (e.g. block entity, unloaded chunk,
         * or fuse tripped); write it the way of the game.
         */
        ELSEWHERE,

        /**
         * Live block state does not match the expected state;
         * caller should handle drift.
         */
        DRIFTED
    }

    /**
     * Paste currently bound to this thread, or {@code null}.
     */
    public static PalettePaste current() {
        return CURRENT.get();
    }

    /**
     * Open a paste for {@code world}, or {@code null} when the server classes
     * are not the ones we know.
     */
    public static PalettePaste tryOpen(PasteWorld world) {
        if (!PasteBridge.ready()) return null;
        try {
            Object level = world.getLevel();
            Object source = LevelHandles.GET_CHUNK_SOURCE.invokeExact(level);
            Object map = LevelHandles.CHUNK_MAP.invokeExact(source);
            Object light = LevelHandles.GET_LIGHT.invokeExact(source);
            Object cursor = NotifyHandles.NEW_CURSOR.invokeExact();
            return new PalettePaste(world, level, source, map, light, cursor);
        } catch (Throwable failure) {
            PasteBridge.fail(failure);
            return null;
        }
    }

    /**
     * Section index for a block y, given the chunk's minimum section y.
     */
    public static int sectionIndex(int blockY, int minSectionY) {
        return (blockY >> 4) - minSectionY;
    }

    /**
     * Bind this paste to the calling thread so nested block edits
     * (leaves, fluids) hit it too.
     */
    public void bind() {
        CURRENT.set(this);
    }

    /**
     * End of one turn of a multi-tick paste: flushes client updates, clears the chunk cache
     * and fire probe, and releases the thread binding if bound to this instance.
     * <p>
     * Keeps heightmap and relight state for {@link #close()}.
     */
    public void pause() {
        try {
            notifier.flush();
        } catch (Throwable failure) {
            LOG.log(Level.WARNING, "Client updates during a rollback paste failed.", failure);
        }
        fire.reset();
        chunks.clear();
        unbind();
    }

    /**
     * Bind to the calling thread again after {@link #pause()}.
     */
    public void resume() {
        bind();
    }

    /**
     * Finish all remaining heightmap and relight work and release the thread binding.
     * <p>
     * Safe to call multiple times.
     */
    public void close() {
        try {
            finisher.run(Long.MAX_VALUE);
        } finally {
            unbind();
        }
    }

    /**
     * Advance heightmap and relight work within {@code budgetNanos}.
     *
     * @return {@code true} when all finishing work is complete
     */
    public boolean closeSome(long budgetNanos) {
        return finisher.run(budgetNanos);
    }

    /**
     * Whether the world is currently capturing blocks / trees.
     *
     * @return {@code true} if {@code fuse.dead} or if checking capture state fails
     * (so callers fall back safely to the way of the game).
     */
    public boolean capturing() {
        if (fuse.dead) return true;
        if (capture != 0) return capture > 0;
        if (LevelHandles.CAPTURE_BLOCKS == null && LevelHandles.CAPTURE_TREE == null) {
            capture = -1;
            return false;
        }
        try {
            boolean on = LevelHandles.CAPTURE_BLOCKS != null
                    && (boolean) LevelHandles.CAPTURE_BLOCKS.invokeExact(level);
            if (!on && LevelHandles.CAPTURE_TREE != null) {
                on = (boolean) LevelHandles.CAPTURE_TREE.invokeExact(level);
            }
            capture = (byte) (on ? 1 : -1);
            return on;
        } catch (Throwable failure) {
            fuse.trip(failure);
            return true;
        }
    }

    /**
     * Live block state at {@code (x, y, z)}, or {@code null} when unloaded,
     * out of bounds, or on failure.
     */
    public Object read(int x, int y, int z) {
        if (fuse.dead) return null;
        try {
            PasteChunk chunk = chunks.get(x >> 4, z >> 4);
            if (chunk == null) return null;
            Object section = chunk.section(y);
            if (section == null) return null;
            return ChunkHandles.GET_STATE.invokeExact(section, x & 15, y & 15, z & 15);
        } catch (Throwable failure) {
            fuse.trip(failure);
            return null;
        }
    }

    /**
     * Whether the section containing {@code (x, y, z)} certainly contains no fire.
     */
    public boolean fireFreeAt(int x, int y, int z) {
        return fire.freeAt(x, y, z);
    }

    /**
     * The server state written as {@code data}, or {@code null} when there is none.
     */
    public Object stateOf(String data) {
        return traits.stateOf(data);
    }

    /**
     * Whether {@code state} is an air block state.
     */
    public boolean isAir(Object state) {
        return traits.isAir(state);
    }

    /**
     * Whether {@code state} has a block entity.
     */
    public boolean hasBlockEntity(Object state) {
        return traits.hasBlockEntity(state);
    }

    /**
     * What {@code state} is to a restore.
     */
    public Set<BlockTrait> kinds(Object state) {
        return traits.kinds(state);
    }

    /**
     * How far {@code state} says the log is: 0 for a log itself, -1 for what is no part of a tree.
     */
    public int logDistance(Object state) {
        return traits.logDistance(state);
    }

    /**
     * Whether {@code state} is leaves that stay without a log.
     */
    public boolean persistentLeaves(Object state) {
        return traits.persistentLeaves(state);
    }

    /**
     * String representation of {@code state}'s block data.
     */
    public String asString(Object state) {
        return traits.asString(state);
    }

    /**
     * Replace block at {@code (x, y, z)} with {@code data} when neither
     * existing nor target state is a block entity.
     *
     * @return {@code true} if already equal or written; {@code false} if caller
     * must go the way of the game.
     */
    public boolean replace(int x, int y, int z, String data) {
        if (capturing()) return false;
        Object next = traits.stateOf(data);
        if (next == null || traits.hasBlockEntity(next)) return false;
        Object live = read(x, y, z);
        if (live == null || traits.hasBlockEntity(live)) return false;
        if (live == next) return true;
        return commit(x, y, z, live, next);
    }

    /**
     * Write {@code next} over current block state.
     *
     * @return {@code true} if written or already equal; {@code false} when
     * chunk / section is unavailable, block entities are involved, or on failure.
     */
    public boolean put(int x, int y, int z, Object next) {
        return commit(x, y, z, null, next);
    }

    /**
     * Write {@code next} when {@code previous} (if non-null) is used as the prior
     * state hint.
     *
     * @return {@code true} if written or already equal; {@code false} when
     * unavailable or on failure.
     */
    public boolean commit(int x, int y, int z, Object previous, Object next) {
        if (fuse.dead || next == null) return false;
        try {
            return put0(x, y, z, previous, next);
        } catch (Throwable failure) {
            fuse.trip(failure);
            return false;
        }
    }

    /**
     * Fast rollback path: writes {@code target} when live block matches
     * {@code expected} (or expected air) and neither side involves a block entity.
     */
    public Fast placeFast(
            int x,
            int y,
            int z,
            Object target,
            Object expected,
            boolean targetAir,
            boolean expectedAir
    ) {
        if (fuse.dead || target == null) return Fast.ELSEWHERE;
        try {
            int targetTraits = traits.of(target);
            if ((targetTraits & StateTraits.ENTITY) != 0) return Fast.ELSEWHERE;
            PasteChunk chunk = chunks.get(x >> 4, z >> 4);
            if (chunk == null) return Fast.ELSEWHERE;
            Object section = chunk.section(y);
            if (section == null) return Fast.ELSEWHERE;
            Object live = ChunkHandles.GET_STATE.invokeExact(section, x & 15, y & 15, z & 15);
            lastRead = live;
            int liveTraits = traits.of(live);
            if ((liveTraits & StateTraits.ENTITY) != 0) return Fast.ELSEWHERE;
            boolean liveAir = (liveTraits & StateTraits.AIR) != 0;
            if (targetAir ? liveAir : live == target) {
                return Fast.UNCHANGED;
            }
            if (!expectedAir && expected == null) return Fast.DRIFTED;
            if (expectedAir ? !liveAir : live != expected) {
                return Fast.DRIFTED;
            }
            writePlain(chunk, section, x, y, z, live, liveTraits, target, targetTraits);
            return Fast.WRITTEN;
        } catch (Throwable failure) {
            fuse.trip(failure);
            return Fast.ELSEWHERE;
        }
    }

    /**
     * Whether {@code state} can be written as one of a run.
     */
    public boolean sectionOnly(Object state) {
        return traits.sectionOnly(state);
    }

    /**
     * Writes blocks of {@code tile} from {@code from} on: those of one section that stand
     * exactly as expected. {@code states} are the tile's shapes, {@code null} for one that
     * has to go on its own.
     *
     * @return where it stopped, {@code from} if it wrote nothing
     */
    public int placeRun(PackedBlocks tile, Object[] states, int from) {
        if (fuse.dead) return from;
        int end = from;
        try {
            PasteChunk chunk = chunks.get(tile.getTileX(), tile.getTileZ());
            if (chunk == null) return from;
            Object section = chunk.section(tile.y(from));
            if (section == null) return from;
            try {
                runs.write(section, tile, states, from);
            } finally {
                end = runs.end;
            }
            for (int i = from; i < end; i++) noteRun(chunk, tile, states, i);
            if (runs.villages) villages.note(tile, states, from, end);
        } catch (Throwable failure) {
            fuse.trip(failure);
        }
        written += end - from;
        return end;
    }

    /**
     * Builds what it can of {@code tile} beside the live sections, lowest first.
     *
     * <p>Any thread: the chunk has to stay loaded, and this paste must write
     * nothing itself.
     *
     * <p>Tiles of one chunk build on each other, so they have to be put in,
     * by {@link #swap}, in the same order.
     */
    public List<SectionDraft> draft(PackedBlocks tile, Object[] states) {
        List<SectionDraft> drafts = new ArrayList<>();
        if (fuse.dead || !SectionHandles.READY) return drafts;
        try {
            PasteChunk chunk = chunks.get(tile.getTileX(), tile.getTileZ());
            if (chunk == null) return drafts;
            for (int from = 0, next; from < tile.size(); from = next) {
                next = tile.sectionEnd(from);
                if (next - from < DRAFT_LEAST) continue;
                int index = sectionIndex(tile.y(from), chunk.minSection);
                if (index < 0 || index >= chunk.sections.length) continue;
                SectionDraft draft = SectionDraft.of(chunk, index, runs, tile, states, from, DRAFT_LEAST);
                if (draft == null) continue;
                draft.lightEdges = relight.edges(tile, states, draft, traits);
                drafts.add(draft);
            }
        } catch (Throwable failure) {
            fuse.trip(failure);
        }
        return drafts;
    }

    /**
     * Puts {@code draft} of {@code tile} in the world.
     *
     * @return {@code false} when the section is no longer what it was made of;
     * nothing is written then.
     */
    public boolean swap(PackedBlocks tile, SectionDraft draft) {
        if (fuse.dead) return false;
        boolean in = false;
        try {
            PasteChunk chunk = chunks.get(tile.getTileX(), tile.getTileZ());
            if (chunk == null) return false;
            Object section = chunk.section(tile.y(draft.from));
            if (section == null || !draft.swapInto(section)) return false;
            in = true;
            written += draft.until - draft.from;
            heightmaps.note(chunk, draft);
            chunk.lightEdges |= draft.lightEdges;
            chunk.lit.add(draft.lit);
            markUnsaved(chunk);
            notifier.queue(chunk, tile, draft.from, draft.until);
        } catch (Throwable failure) {
            fuse.trip(failure);
        }
        return in;
    }

    private static void markUnsaved(PasteChunk chunk) throws Throwable {
        if (chunk.unsaved) return;
        ChunkHandles.MARK_UNSAVED.invokeExact(chunk.nms);
        chunk.unsaved = true;
    }

    private void noteRun(PasteChunk chunk, PackedBlocks tile, Object[] states, int index) throws Throwable {
        int cell = tile.cell(index);
        int localX = cell & 15;
        int localZ = cell >> 4 & 15;
        heightmaps.note(chunk, localX, cell >> 8, localZ);
        notifier.queue(chunk, localX, localZ, cell >> 8);
        markUnsaved(chunk);
        if (RelightQueue.done(chunk.lightEdges)) return;
        Object before = states[tile.expectedSlot(index)];
        Object next = states[tile.targetSlot(index)];
        relight.note(chunk, localX, cell >> 8, localZ, before, traits.of(before), next, traits.of(next));
    }

    private PalettePaste(PasteWorld world, Object level, Object chunkSource, Object chunkMap, Object light, Object cursor) {
        this.world = world;
        this.level = level;
        this.traits = new StateTraits(world, fuse);
        this.heightmaps = new HeightmapSettler(traits, dirty);
        this.runs = new SectionPaste(traits);
        this.chunks = new ChunkCache(level, chunkMap);
        this.fire = new FireProbe(fuse, chunks, traits);
        this.notifier = new ChangeNotifier(world, chunkSource, cursor, dirty);
        this.relight = new RelightQueue(world, light, dirty);
        this.villages = new PoiPaste(level, traits);
        this.finisher = new PasteFinisher(dirty, notifier, relight, heightmaps);
    }

    private void unbind() {
        if (CURRENT.get() == this) CURRENT.remove();
    }

    private boolean put0(int x, int y, int z, Object previous, Object next) throws Throwable {
        PasteChunk chunk = chunks.get(x >> 4, z >> 4);
        if (chunk == null) return false;
        Object section = chunk.section(y);
        if (section == null) return false;

        Object before = previous != null
                ? previous
                : ChunkHandles.GET_STATE.invokeExact(section, x & 15, y & 15, z & 15);
        if (before == next) return true;

        int beforeTraits = traits.of(before);
        int nextTraits = traits.of(next);
        if ((beforeTraits & StateTraits.ENTITY) != 0 || (nextTraits & StateTraits.ENTITY) != 0) {
            return false;
        }

        writePlain(chunk, section, x, y, z, before, beforeTraits, next, nextTraits);
        return true;
    }

    private void writePlain(
            PasteChunk chunk,
            Object section,
            int x,
            int y,
            int z,
            Object before,
            int beforeTraits,
            Object next,
            int nextTraits
    ) throws Throwable {
        int localX = x & 15;
        int localZ = z & 15;
        Object placed = ChunkHandles.SET_STATE.invokeExact(section, localX, y & 15, localZ, next, true);
        if (placed != null && placed != before && placed != next) {
            before = placed;
            beforeTraits = traits.of(before);
        }
        heightmaps.note(chunk, localX, y, localZ);
        markUnsaved(chunk);
        notifier.queue(chunk, localX, localZ, y);
        if (((beforeTraits | nextTraits) & StateTraits.POI) != 0) {
            Object pos = LevelHandles.NEW_POS.invokeExact(x, y, z);
            LevelHandles.UPDATE_POI.invokeExact(level, pos, before, next);
        }
        relight.note(chunk, localX, y, localZ, before, beforeTraits, next, nextTraits);
        written++;
    }
}
