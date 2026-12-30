package com.tracel.api.history

import com.tracel.api.actor.Actor
import com.tracel.api.internal.async
import com.tracel.api.item.GameItem
import com.tracel.api.item.ItemKind
import com.tracel.api.result.Result
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import com.tracel.api.result.TracelException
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
 * What comes back is plain values, safe on any thread. `api-paper` and `api-mod` also take the
 * blocks, worlds and items of the server.
 *
 * @since 1.0.x
 */
public interface HistoryReads {
    /**
     * What [query] reads, newest first.
     *
     * Nothing is read yet: [History] reads as it is asked.
     *
     * @param query where, when and which records to read.
     *
     * @return a lazy view of what [query] finds.
     */
    public fun read(query: HistoryQuery): History

    /**
     * What happened inside [where], newest first.
     *
     * @param where the area to read.
     * @param last how far back to go, or `null` for the very beginning.
     * @param what which records to read.
     * @param build narrows it further.
     *
     * @return a lazy view of what was found.
     *
     * @throws IllegalArgumentException when [last] is not positive.
     */
    public fun read(
        where: LookupArea,
        last: Duration? = null,
        what: RecordFilter = RecordFilter(),
        build: ReadSpec.() -> Unit = {},
    ): History = read(ReadSpec(last?.let(::ago), what).apply(build).of(where))

    /**
     * Records as they are written from now on, oldest first, for as long
     * as the flow is collected.
     *
     * Each arrives a second or two after it happened, once it is on disk.
     *
     * A read that fails ends the flow with a [TracelException]. It also ends when `Tracel` stops,
     * or once `until` is past.
     *
     * @param query where and which records to hear about; a `since` in the past changes nothing.
     *
     * @return a flow that starts at the moment of this call.
     */
    public fun watch(query: HistoryQuery): Flow<HistoryRecord>

    /**
     * [watch] of [where].
     *
     * @param where the area to watch.
     * @param what which records to hear about.
     * @param build narrows it further.
     *
     * @return a flow that starts at the moment of this call.
     */
    public fun watch(where: LookupArea, what: RecordFilter = RecordFilter(), build: ReadSpec.() -> Unit = {}): Flow<HistoryRecord> =
        watch(ReadSpec(what = what).apply(build).of(where))

    /**
     * Whoever last changed the block at [place], the world's own doings left out.
     *
     * Fails with [HistoryReadError.NotFound] when nobody has, and [HistoryReadError.Failed] when
     * the read broke.
     *
     * @param place the block to ask about.
     *
     * @return who it was.
     */
    public suspend fun lastTouched(place: BlockPlace): Result<Actor, HistoryReadError>

    /**
     * Who took [kind] out of the container [chest], most taken first,
     * with [build] narrowing what is counted.
     *
     * A plain [kind], one without a variant, counts every variant of its material.
     *
     * Fails with a [HistoryReadError] when the read broke or [build] asks for something history
     * cannot answer.
     *
     * @param chest where the container is.
     * @param kind the item to count.
     * @param last how far back to go, or `null` for the very beginning.
     * @param build narrows it further.
     *
     * @return everybody who took any; empty when nobody did.
     *
     * @throws IllegalArgumentException when [last] is not positive.
     */
    public suspend fun whoTook(
        chest: BlockPlace,
        kind: ItemKind,
        last: Duration? = null,
        build: ReadSpec.() -> Unit = {},
    ): Result<List<ContainerTaker>, HistoryReadError>

    /**
     * What kind of item [item] is, as history names it: for `what { item(kind) }` and [whoTook].
     *
     * @param item the stack to name; its count does not matter.
     *
     * @return its kind, the variant included.
     */
    public fun kindOf(item: GameItem): ItemKind

    /**
     * Where an item of [kind] last came into being: crafted, dropped by a mob,
     * spawned in creative. For a renamed or enchanted item that is usually
     * the one and only time; for plain cobblestone it is just the latest.
     *
     * Reads back through history until it finds one, so a kind that never
     * appeared reads all of it.
     *
     * Fails with [HistoryReadError.NotFound] when it never appeared, and
     * [HistoryReadError.Failed] when the read broke.
     *
     * @param kind the exact item to look for, the variant included.
     *
     * @return the move that brought it into being.
     */
    public suspend fun origin(kind: ItemKind): Result<ItemFlow, HistoryReadError>

    /**
     * A fresh, empty [ActorFacts], to learn from the records read through here.
     */
    public fun actorFacts(): ActorFacts

    /**
     * Waits until what was captured so far is on disk, so a read after it sees it.
     *
     * @return `false` when some of it was still on its way when the wait ran out.
     */
    public suspend fun settle(): Boolean

    /**
     * [read], for `Java`.
     *
     * @param where the area to read.
     * @param last how far back to go.
     * @param build narrows it further.
     *
     * @return a lazy view of what was found.
     *
     * @throws IllegalArgumentException when [last] is not positive.
     */
    public fun read(where: LookupArea, last: JavaDuration, build: Consumer<ReadSpec>): History =
        read(ReadSpec(ago(last)).also(build::accept).of(where))

    /**
     * [read] from the very beginning, for `Java`.
     *
     * @param where the area to read.
     * @param build narrows it further.
     *
     * @return a lazy view of what was found.
     */
    public fun read(where: LookupArea, build: Consumer<ReadSpec>): History =
        read(ReadSpec().also(build::accept).of(where))

    /**
     * [lastTouched], for `Java`.
     *
     * @param place the block to ask about.
     *
     * @return completes with what [lastTouched] returns.
     */
    public fun lastTouchedAsync(place: BlockPlace): CompletableFuture<Result<Actor, HistoryReadError>> =
        async { lastTouched(place) }

    /**
     * [whoTook], for `Java`.
     *
     * @param chest where the container is.
     * @param kind the item to count.
     * @param build narrows it further, the time included.
     *
     * @return completes with what [whoTook] returns.
     */
    public fun whoTookAsync(
        chest: BlockPlace,
        kind: ItemKind,
        build: Consumer<ReadSpec>,
    ): CompletableFuture<Result<List<ContainerTaker>, HistoryReadError>> =
        async { whoTook(chest, kind) { build.accept(this) } }

    /**
     * [origin], for `Java`.
     *
     * @param kind the exact item to look for, the variant included.
     *
     * @return completes with what [origin] returns.
     */
    public fun originAsync(kind: ItemKind): CompletableFuture<Result<ItemFlow, HistoryReadError>> =
        async { origin(kind) }
}
