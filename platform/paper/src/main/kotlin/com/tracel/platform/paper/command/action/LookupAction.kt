package com.tracel.platform.paper.command.action

import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.RecordKind
import com.tracel.api.history.What
import com.tracel.api.result.Res
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import com.tracel.engine.common.io.attempt
import com.tracel.engine.model.event.EventKind
import com.tracel.platform.paper.api.CommandApi
import com.tracel.platform.paper.api.addon.Extensions
import com.tracel.platform.paper.api.read.ApiConversions
import com.tracel.platform.paper.api.read.HistoryRows
import com.tracel.platform.paper.bukkit.command.resolvePlayerUuid
import com.tracel.platform.paper.bukkit.shadow.ChunkShadow
import com.tracel.platform.paper.bukkit.shadow.GenesisAudit
import com.tracel.platform.paper.bukkit.shadow.UnseenChanges
import com.tracel.platform.paper.command.action.support.LookupSearch
import com.tracel.platform.paper.command.action.support.describe
import com.tracel.platform.paper.command.args.action.ActionArgument
import com.tracel.platform.paper.command.args.lookup.ParsedLookupArgs
import com.tracel.platform.paper.command.args.lookup.lookupQuery
import com.tracel.platform.paper.command.args.rollback.RollbackArgument
import com.tracel.platform.paper.command.args.scope.*
import com.tracel.platform.paper.command.presenter.LookupPresenter
import com.tracel.platform.paper.command.presenter.line.ChangeLinePresenter
import com.tracel.platform.paper.config.PasteSettings
import com.tracel.platform.paper.integration.privatebin.PrivateBin
import com.tracel.platform.paper.services.monitoring.Telemetry
import com.tracel.platform.paper.util.concurrent.ClickGate
import com.tracel.platform.paper.util.text.*
import kotlinx.coroutines.*
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.block.Block
import org.bukkit.command.CommandSender
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import java.net.URI
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * Action responsible for executing transaction and world log lookups.
 */
class LookupAction internal constructor(
    private val scope: CoroutineScope,
    private val unseen: UnseenChanges?,
    private val genesis: GenesisAudit?,
    private val rows: HistoryRows,
    private val paste: PasteSettings,
    private val api: CommandApi,
) {
    private val searches = ConcurrentHashMap<Any, LookupSearch>()
    private val answers = ConcurrentHashMap<Any, Job>()
    private val inspections = ClickGate<Any>()

    private data class Inspected(val place: BlockPlace, val entity: UUID?)

    /**
     * The command and the place of the sender's last search, for a refresh.
     */
    fun last(sender: CommandSender): Pair<String, Location?>? =
        searches[key(sender)]?.let { it.parsed.command to it.parsed.anchor }

    /**
     * Shows [page] of the sender's last search.
     */
    fun turn(sender: CommandSender, page: Int) {
        val search = searches[key(sender)]
        if (search == null) sender.send("lookup.no_search") else show(sender, search, page)
    }

    /**
     * The whole of the sender's last search, encrypted and put on the `privatebin.net`
     * server the config names.
     */
    fun export(sender: CommandSender) {
        val search = searches[key(sender)] ?: return sender.send("lookup.no_search")
        val locale = (sender as? Player)?.locale() ?: Locale.ENGLISH
        sender.send("lookup.export.start")
        scope.launch {
            val done = attempt {
                val taken = when (val read = search.export(MAX_LINES, locale)) {
                    is Res.Ok -> read.value
                    is Res.Err -> error(read.error.describe())
                }
                if (taken.lines.isEmpty()) return@attempt null
                val text = ChangeLinePresenter.document(
                    lines = taken.lines,
                    more = taken.more,
                    command = search.parsed.command,
                    nowMillis = System.currentTimeMillis(),
                    locale = locale,
                )
                (val url, val expire, val burn) = paste
                PrivateBin(URI.create(url), expire, burn).upload(text) to taken.lines.size
            }
            done.onSuccess { sent ->
                if (sent == null) sender.send("lookup.no_matches") else LookupPresenter.exported(
                    sender,
                    sent.first,
                    sent.second
                )
            }.onFailure {
                if (it is CancellationException) throw it
                sender.failed("lookup.export.failed", Component.text(unexpected(it)), tr("lookup.export.hint.again"))
            }
        }
    }

    /**
     * What the inspector shows for a click on [block]: the lookup of that one block,
     * pages and all.
     *
     * Call on the thread of the click. The lookup itself may wait behind the one
     * before it.
     */
    @Suppress("DeferredResultUnused")
    fun inspect(sender: CommandSender, block: Block, entity: Entity? = null) {
        val place = BlockPlace.of(block)
        val parsed = ParsedLookupArgs(anchor = block.location, command = "lookup block", all = true, turnings = true)
        val shown = HistoryQuery(area = LookupArea.of(place))
        val said = EventKind.entries.toSet() - INSPECT_HIDDEN
        val events = shown.copy(
            area = if (entity == null) shown.area else LookupArea.World(place.world),
            what = What(
                kinds = setOf(RecordKind.EVENT),
                events = said.mapTo(HashSet(), ApiConversions::event),
                entity = entity?.uniqueId,
            ),
        )
        val extra = Extensions.live.inspect(place)
        genesis?.request(LookupArea.Chunks(place, INSPECT_AHEAD))
        // The click is on this chunk's own thread: its shadow is looked at here, with no hop
        val looked = unseen?.lookHere(LookupArea.of(place)).orEmpty()
        inspections.click(key(sender), Inspected(place, entity?.uniqueId)) { done ->
            runLookup(sender, listOf(shown, events), parsed, extra, looked).invokeOnCompletion { done() }
        }
    }

    /**
     * The player is gone; so is whatever they were waiting to see.
     */
    fun forget(player: UUID) = inspections.forget(player)

    /**
     * Executes lookup.
     */
    fun execute(sender: CommandSender, parsed: ParsedLookupArgs) {
        if (parsed.errors.isNotEmpty()) {
            refuse(sender, parsed.errors)
            return
        }
        Telemetry.flags(Telemetry.LOOKUP_FLAGS, parsed)

        val unresolved = (parsed.users + parsed.notUsers).filter { resolvePlayerUuid(it) == null }
        if (unresolved.isNotEmpty()) {
            refuse(sender, unresolved.map { tr("common.reason.unknown_player", "name" to it) })
            return
        }
        val users = parsed.users.mapNotNull { resolvePlayerUuid(it) }
        val notUsers = parsed.notUsers.mapNotNull { resolvePlayerUuid(it) }

        val actions = ActionArgument.parse(parsed.actions, parsed.notActions)
        val actionProblems = actionProblems(actions, parsed.actions + parsed.notActions)
        if (actionProblems.isNotEmpty()) {
            refuse(sender, actionProblems)
            return
        }

        val scope = parsed.scope
        val region = parsed.region(sender)
        val named = region?.world ?: parsed.world?.let { Bukkit.getWorld(it) }
        if (parsed.world != null && named == null) {
            refuse(sender, listOf(unknownPlace(parsed.world)))
            return
        }
        val unbounded = RollbackArgument.missingBounds(parsed, inRegion = region != null)
        if (unbounded.isNotEmpty()) {
            refuse(sender, unbounded)
            return
        }
        val center = if (scope != null) parsed.anchor ?: (sender as? Player)?.location else null
        scopeProblem(scope, center, named)?.let {
            refuse(sender, listOf(it))
            return
        }

        val area = region?.area ?: areaOf(center, scope, parsed.horizontalOnly, named)
        val events = if ((parsed.all || parsed.text != null) && parsed.actions.isEmpty()) EventKind.entries.toSet() - actions.excludedEvents else actions.events
        val query = parsed.lookupQuery(users, actions, area, events, notUsers)

        runLookup(sender, listOf(query), parsed.copy(anchor = center))
    }

    private fun key(sender: CommandSender): Any = (sender as? Player)?.uniqueId ?: sender.name

    private fun show(sender: CommandSender, search: LookupSearch, page: Int) {
        answer(sender) { render(sender, search, page) }
    }

    private fun answer(sender: CommandSender, block: suspend CoroutineScope.() -> Unit): Job {
        val who = key(sender)
        val job = scope.launch(start = CoroutineStart.LAZY, block = block)
        answers.put(who, job)?.cancel()
        job.invokeOnCompletion { answers.remove(who, job) }
        job.start()
        return job
    }

    private suspend fun render(
        sender: CommandSender,
        search: LookupSearch,
        page: Int,
        extra: List<Component> = emptyList(),
    ) {
        val view = when (val read = search.page(page)) {
            is Res.Ok -> read.value
            is Res.Err -> return sender.failed(
                "lookup.failed", Component.text(read.error.describe()), tr("lookup.hint.again"),
            )
        }
        LookupPresenter.render(sender, view, search)
        extra.forEach(sender::sendMessage)
    }

    private fun refuse(sender: CommandSender, reasons: List<Component>) =
        sender.failed("lookup.failed", reasons.asReason(), tr("common.hint.fix_flags", "command" to "lookup"))

    private fun runLookup(
        sender: CommandSender,
        queries: List<HistoryQuery>,
        parsed: ParsedLookupArgs,
        extra: List<Component> = emptyList(),
        looked: List<ChunkShadow>? = null,
    ): Job = answer(sender) {
        val looks = queries.mapNotNull { query -> genesis?.request(query.area) }
        val late = if (looks.isEmpty()) null else async { looks.awaitAll(); Unit }
        // A change no event reported may be a second old; whoever asks about a place sees it all the same
        unseen?.let { unseen ->
            if (looked != null) unseen.settleSoon(looked)
            else for (query in queries) unseen.lookNow(query.area)
        }
        val flushed = api.reads.settle()
        val search = LookupSearch(api.reads, rows, queries, parsed, flushed, late, scope)
        searches.put(key(sender), search)?.close()
        render(sender, search, parsed.page, extra)
    }

    companion {
        private val INSPECT_HIDDEN = setOf(
            EventKind.CHAT,
            EventKind.COMMAND,
            EventKind.JOIN,
            EventKind.QUIT,
        )

        private const val MAX_LINES = 50_000
        private const val INSPECT_AHEAD = 1

    }
}
