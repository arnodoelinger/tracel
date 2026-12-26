package com.tracel.api.history

import com.tracel.api.Unstable
import com.tracel.api.actor.Actor
import com.tracel.api.internal.async
import com.tracel.api.item.GameItem
import com.tracel.api.item.ItemKind
import com.tracel.api.result.Res
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer
import kotlin.time.Duration
import kotlinx.coroutines.flow.Flow
import java.time.Duration as JavaDuration

/**
 * Reading history. Open to every plugin:
 *
 * ```
 * val history = reads.read(LookupArea.Server, last = 2.hours) {
 *     what { by(griefer); only(RecordKind.BLOCK) }
 * }
 * history.records.collect { ... }
 * ```
 *
 * Where is always said; the time is not, and without one it reads from the very beginning.
 *
 * What comes back is plain values, safe on any thread. `api-paper` and `api-fabric` also take the
 * blocks, worlds and items of the server.
 *
 * @since 1.0.x
 */
@Unstable
public interface HistoryReads {
    /**
     * What [query] reads, newest first.
     */
    public fun read(query: HistoryQuery): History

    /**
     * What happened inside [where], newest first.
     */
    public fun read(
        where: LookupArea,
        last: Duration? = null,
        what: What = What(),
        build: Reading.() -> Unit = {},
    ): History = read(Reading(last?.let(::ago), what).apply(build).of(where))

    /**
     * Records as they are written from now on, oldest first, for as long
     * as the flow is collected.
     *
     * Each arrives a second or two after it happened, once it is on disk.
     */
    public fun watch(query: HistoryQuery): Flow<HistoryRecord>

    /**
     * [watch] of [where].
     */
    public fun watch(where: LookupArea, what: What = What(), build: Reading.() -> Unit = {}): Flow<HistoryRecord> =
        watch(Reading(what = what).apply(build).of(where))

    /**
     * Whoever last changed the block at [place], the world's own doings left out.
     *
     * [HistoryReadError.NotFound] when nobody has.
     */
    public suspend fun lastTouched(place: BlockPlace): Res<Actor, HistoryReadError>

    /**
     * Who took [kind] out of the container [chest], most taken first,
     * with [build] narrowing what is counted.
     */
    public suspend fun whoTook(
        chest: BlockPlace,
        kind: ItemKind,
        last: Duration? = null,
        build: Reading.() -> Unit = {},
    ): Res<List<ContainerTaker>, HistoryReadError>

    /**
     * What kind of item [item] is, as history names it: for `what { item(kind) }` and [whoTook].
     */
    public fun kindOf(item: GameItem): ItemKind

    /**
     * Where an item of [kind] last came into being: crafted, dropped by a mob,
     * spawned in creative. For a renamed or enchanted item that is usually
     * the one and only time; for plain cobblestone it is just the latest.
     *
     * Reads back through history until it finds one, so a kind that never
     * appeared reads all of it.
     */
    public suspend fun origin(kind: ItemKind): Res<ItemFlow, HistoryReadError>

    /**
     * A fresh, empty [ActorFacts], to learn from the records read through here.
     */
    public fun actorFacts(): ActorFacts

    /**
     * Waits until what was captured so far is on disk, so a read after it sees it.
     *
     * @return `false` when some of it was still on its way when the wait ran out
     */
    public suspend fun settle(): Boolean

    /**
     * [read], for `Java`.
     */
    public fun read(where: LookupArea, last: JavaDuration, build: Consumer<Reading>): History =
        read(Reading(ago(last)).also(build::accept).of(where))

    /**
     * [read] from the very beginning, for `Java`.
     */
    public fun read(where: LookupArea, build: Consumer<Reading>): History =
        read(Reading().also(build::accept).of(where))

    /**
     * [lastTouched], for `Java`.
     */
    public fun lastTouchedAsync(place: BlockPlace): CompletableFuture<Res<Actor, HistoryReadError>> =
        async { lastTouched(place) }

    /**
     * [whoTook], for `Java`.
     */
    public fun whoTookAsync(
        chest: BlockPlace,
        kind: ItemKind,
        build: Consumer<Reading>,
    ): CompletableFuture<Res<List<ContainerTaker>, HistoryReadError>> =
        async { whoTook(chest, kind) { build.accept(this) } }

    /**
     * [origin], for `Java`.
     */
    public fun originAsync(kind: ItemKind): CompletableFuture<Res<ItemFlow, HistoryReadError>> =
        async { origin(kind) }
}
