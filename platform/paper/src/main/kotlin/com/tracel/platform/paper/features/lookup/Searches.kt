package com.tracel.platform.paper.features.lookup

import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.HistoryReads
import com.tracel.api.result.Res
import com.tracel.engine.common.io.attempt
import com.tracel.platform.common.command.flag.ParsedLookupArgs
import com.tracel.platform.common.command.lookup.LookupDesk
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.config.PasteSettings
import com.tracel.platform.common.integration.privatebin.PrivateBin
import com.tracel.platform.common.util.text.describe
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.send
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.text.unexpected
import com.tracel.platform.paper.bukkit.shadow.ChunkShadow
import com.tracel.platform.paper.bukkit.shadow.GenesisAudit
import com.tracel.platform.paper.bukkit.shadow.UnseenChanges
import com.tracel.platform.paper.features.lookup.line.ChangeLinePresenter
import net.kyori.adventure.text.Component
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*

/**
 * What tells one caller from another: the console has no id.
 */
internal val Caller.key: Any get() = uuid ?: name

private const val MAX_LINES = 50_000

/**
 * The last search of every caller, whichever command it came from.
 */
internal class Searches(
    private val scope: CoroutineScope,
    private val unseen: UnseenChanges?,
    private val genesis: GenesisAudit?,
    private val reads: HistoryReads,
    private val paste: PasteSettings,
) : LookupDesk {
    private val searches = ConcurrentHashMap<Any, LookupSearch>()
    private val answers = ConcurrentHashMap<Any, Job>()

    override fun last(caller: Caller): ParsedLookupArgs? = searches[caller.key]?.parsed

    override fun search(caller: Caller, query: HistoryQuery, parsed: ParsedLookupArgs) {
        val _ = search(caller, listOf(query), parsed)
    }

    override fun turn(caller: Caller, page: Int) {
        val search = searches[caller.key] ?: return
        val _ = answer(caller) { show(caller, search, page) }
    }

    // Encrypted, and put on the privatebin of the config
    override fun export(caller: Caller) {
        val search = searches[caller.key] ?: return
        caller.send("lookup.export.start")
        scope.launch {
            attempt {
                val taken = when (val read = search.export(MAX_LINES, caller.locale)) {
                    is Res.Ok -> read.value
                    is Res.Err -> error(read.error.describe())
                }
                if (taken.lines.isEmpty()) return@launch caller.send("lookup.no_matches")
                val text = ChangeLinePresenter.document(
                    lines = taken.lines,
                    more = taken.more,
                    command = search.parsed.command,
                    nowMillis = System.currentTimeMillis(),
                    locale = caller.locale,
                )
                (val url, val expire, val burn) = paste
                caller.exported(PrivateBin(URI.create(url), expire, burn).upload(text), taken.lines.size)
            }.onFailure {
                caller.failed("lookup.export.failed", Component.text(unexpected(it)), tr("lookup.export.hint.again"))
            }
        }
    }

    /**
     * Looks up [queries] and answers with the first page, then with [extra].
     *
     * [looked] are the chunks whose shadow was looked at already.
     */
    fun search(
        caller: Caller,
        queries: List<HistoryQuery>,
        parsed: ParsedLookupArgs,
        extra: List<Component> = emptyList(),
        looked: List<ChunkShadow>? = null,
    ): Job = answer(caller) {
        val looks = queries.mapNotNull { query -> genesis?.request(query.area) }
        val late = if (looks.isEmpty()) null else async { looks.awaitAll(); Unit }
        // A change no event reported may be a second old; whoever asks about a place sees it all the same
        unseen?.let { unseen ->
            if (looked != null) unseen.settleSoon(looked)
            else for (query in queries) unseen.lookNow(query.area)
        }
        val flushed = reads.settle()
        val search = LookupSearch(
            reads = reads,
            queries = queries,
            parsed = parsed,
            flushed = flushed,
            late = late,
            scope = scope,
        )
        searches.put(caller.key, search)?.close()
        show(caller, search, parsed.page)
        extra.forEach(caller::sendMessage)
    }

    private suspend fun show(caller: Caller, search: LookupSearch, page: Int) {
        when (val read = search.page(page)) {
            is Res.Ok -> caller.page(read.value, search)
            is Res.Err -> caller.failed("lookup.failed", Component.text(read.error.describe()), tr("lookup.hint.again"))
        }
    }

    // One answer at a time for each caller: a new one stops the one before it
    private fun answer(caller: Caller, work: suspend CoroutineScope.() -> Unit): Job {
        val who = caller.key
        val job = scope.launch(start = CoroutineStart.LAZY, block = work)
        answers.put(who, job)?.cancel()
        job.invokeOnCompletion { answers.remove(who, job) }
        job.start()
        return job
    }
}
