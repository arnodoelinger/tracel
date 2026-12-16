package com.tracel.platform.paper.command.args.lookup

import com.tracel.api.addon.FlagInput
import com.tracel.api.result.Res
import com.tracel.platform.paper.api.addon.Extensions
import com.tracel.platform.paper.command.args.scope.ScopeArgument
import com.tracel.platform.paper.command.args.scope.withScope
import com.tracel.platform.paper.command.args.time.TimeArgument
import com.tracel.platform.paper.command.args.time.TimeExpr
import com.tracel.platform.paper.command.suggest.LookupSuggest
import com.tracel.platform.paper.command.suggest.SuggestLists
import com.tracel.platform.paper.services.monitoring.Telemetry
import com.tracel.platform.common.failure.messageOrName
import com.tracel.platform.paper.util.text.said
import com.tracel.platform.paper.util.text.tr
import com.tracel.platform.paper.util.units.parseDuration
import java.util.UUID

private val QUOTED = listOf("contains:\"", "c:\"", "name:\"", "n:\"")

private val LOOKUP_ARGUMENTS: List<LookupArgument> = listOf(
    LookupArgument.Flag("#preview") { it.copy(preview = true) },
    LookupArgument.Flag("#blocks") { it.copy(structureOnly = true) },
    LookupArgument.Flag("#items") { it.copy(materialOnly = true) },
    LookupArgument.Flag("#explosion") { it.copy(actions = it.actions + "explosion") },
    LookupArgument.Flag("#strict") { it.copy(strict = true) },
    LookupArgument.Flag("#confirm") { it.copy(confirmed = true) },
    LookupArgument.Flag("#each") { it.copy(each = true) },
    LookupArgument.Flag("#natural") { it.copy(natural = true) },
    LookupArgument.Flag("#all") { it.copy(natural = true, all = true) },
    LookupArgument.Flag("#wide") { it.copy(horizontalOnly = true) },

    LookupArgument.Multi("user:", { it.users }, { r, v -> r.copy(users = v) }, { it.onlinePlayerNames }) { r, v -> r.copy(notUsers = r.notUsers + v) },
    LookupArgument.Multi("item:", { it.items }, { r, v -> r.copy(items = v) }, { it.itemNames }) { r, v -> r.copy(notItems = r.notItems + v) },
    LookupArgument.Multi("block:", { it.items }, { r, v -> r.copy(items = v) }, { it.blockNames }) { r, v -> r.copy(notItems = r.notItems + v) },
    LookupArgument.Multi("entity:", { it.entities }, { r, v -> r.copy(entities = v) }, { it.entityNames }) { r, v -> r.copy(notEntities = r.notEntities + v) },
    LookupArgument.Multi("action:", { it.actions }, { r, v -> r.copy(actions = v) }, { it.causeNames }) { r, v -> r.copy(notActions = r.notActions + v) },
    LookupArgument.Parsed(
        "scope:",
        { v, _ -> ScopeArgument.parse(v) },
        { r, v -> r.withScope(v) },
        { ScopeArgument.suggestions(it.worldNames) }),
    LookupArgument.Parsed(
        "before:",
        { v, now -> parseDuration(v)?.let { now - it } },
        { r, v -> r.copy(until = earlier(r.until, v)) },
        { TimeArgument.durationSuggestions() }),
    LookupArgument.Parsed(
        "after:",
        { v, now -> parseDuration(v)?.let { now - it } },
        { r, v -> r.copy(since = later(r.since, v)) },
        { TimeArgument.durationSuggestions() }),
    LookupArgument.Parsed(
        "time:",
        { v, now -> TimeArgument.parseExpr(v, now) },
        { r, v -> r.within(v) },
        { TimeArgument.timeSuggestions() }),

    LookupArgument.Parsed("contains:", { v, _ -> v.ifBlank { null } }, { r, v -> r.copy(text = v) }),
    LookupArgument.Parsed("c:", { v, _ -> v.ifBlank { null } }, { r, v -> r.copy(text = v) }),
    LookupArgument.Parsed("name:", { v, _ -> v.ifBlank { null } }, { r, v -> r.copy(name = v) }),
    LookupArgument.Parsed("n:", { v, _ -> v.ifBlank { null } }, { r, v -> r.copy(name = v) }),

    LookupArgument.Parsed("page:", { v, _ -> pageOf(v) }, { r, v -> r.copy(page = v) }, { listOf("last") }),

    // Aliases
    LookupArgument.Parsed("p:", { v, _ -> pageOf(v) }, { r, v -> r.copy(page = v) }, { listOf("last") }),
    LookupArgument.Multi("u:", { it.users }, { r, v -> r.copy(users = v) }, { it.onlinePlayerNames }) { r, v -> r.copy(notUsers = r.notUsers + v) },
    LookupArgument.Multi("i:", { it.items }, { r, v -> r.copy(items = v) }, { it.itemNames }) { r, v -> r.copy(notItems = r.notItems + v) },
    LookupArgument.Multi("b:", { it.items }, { r, v -> r.copy(items = v) }, { it.blockNames }) { r, v -> r.copy(notItems = r.notItems + v) },
    LookupArgument.Multi("e:", { it.entities }, { r, v -> r.copy(entities = v) }, { it.entityNames }) { r, v -> r.copy(notEntities = r.notEntities + v) },
    LookupArgument.Multi("a:", { it.actions }, { r, v -> r.copy(actions = v) }, { it.causeNames }) { r, v -> r.copy(notActions = r.notActions + v) },
    LookupArgument.Parsed(
        "s:",
        { v, _ -> ScopeArgument.parse(v) },
        { r, v -> r.withScope(v) },
        { ScopeArgument.suggestions(it.worldNames) }),
    LookupArgument.Parsed(
        "t:",
        { v, now -> TimeArgument.parseExpr(v, now) },
        { r, v -> r.within(v) },
        { TimeArgument.timeSuggestions() }),
)

/**
 * Where the sender of a command line stands, for the flags addons add.
 */
internal class FlagHere(val world: UUID?, val player: UUID?) {
    companion {
        val NOWHERE = FlagHere(null, null)
    }
}

/**
 * Suggest lookup token.
 */
fun suggestLookupToken(
    partial: String,
    onlinePlayerNames: List<String>,
    worldNames: List<String>,
    causeNames: List<String>,
    itemNames: List<String> = emptyList(),
    blockNames: List<String> = emptyList(),
): List<String> = LookupSuggest.suggest(
    line = partial,
    lists = SuggestLists(
        onlinePlayers = onlinePlayerNames,
        worldNames = worldNames,
        actionNames = causeNames,
        itemNames = itemNames,
        blockNames = blockNames,
    ),
).map { it.text }

/**
 * The names of `Tracel`'s own flags, `t` and `scope` among them, which an addon may not take.
 */
internal fun builtInFlags(): Set<String> =
    LOOKUP_ARGUMENTS.filter { it.prefix.endsWith(":") }.mapTo(HashSet()) { it.prefix.removeSuffix(":") }

/**
 * Parses flag tokens. Every value has its flag: `t:10m`, `s:20b`, `u:Name`; a bare word is an error.
 */
internal fun parseLookupArgs(args: List<String>, nowMillis: Long, here: FlagHere = FlagHere.NOWHERE): ParsedLookupArgs =
    joinQuoted(args).fold(ParsedLookupArgs()) { result, token ->
        LOOKUP_ARGUMENTS.firstOrNull { it matches token }?.apply(result, token, nowMillis)
            ?: result.addonFlag(token, here)
            ?: result.copy(errors = result.errors + tr("common.invalid", "token" to token))
    }

/**
 * What is set here stays; what is empty here comes from [preset]. Errors of both are kept.
 */
internal fun ParsedLookupArgs.filledFrom(preset: ParsedLookupArgs): ParsedLookupArgs = copy(
    users = users.ifEmpty { preset.users },
    items = items.ifEmpty { preset.items },
    text = text ?: preset.text,
    name = name ?: preset.name,
    entities = entities.ifEmpty { preset.entities },
    notUsers = notUsers.ifEmpty { preset.notUsers },
    notItems = notItems.ifEmpty { preset.notItems },
    notEntities = notEntities.ifEmpty { preset.notEntities },
    notActions = notActions.ifEmpty { preset.notActions },
    actions = actions.ifEmpty { preset.actions },
    since = if (since == null && until == null) preset.since else since,
    until = if (since == null && until == null) preset.until else until,
    scope = scope ?: preset.scope.takeUnless { everywhere },
    world = world ?: preset.world.takeUnless { everywhere },
    everywhere = everywhere || preset.everywhere && scope == null && world == null,
    horizontalOnly = horizontalOnly || preset.horizontalOnly,
    natural = natural || preset.natural,
    all = all || preset.all,
    each = each || preset.each,
    preview = preview || preset.preview,
    structureOnly = structureOnly || preset.structureOnly,
    materialOnly = materialOnly || preset.materialOnly,
    strict = strict || preset.strict,
    confirmed = confirmed || preset.confirmed,
    errors = errors + preset.errors,
    parts = parts + preset.parts,
)

private fun joinQuoted(args: List<String>): List<String> {
    val out = ArrayList<String>(args.size)
    var open: String? = null
    for (token in args) {
        val joined = open?.let { "$it $token" } ?: token
        val quote = QUOTED.firstOrNull { joined.startsWith(it) }
        if (quote != null && !(joined.length > quote.length && joined.endsWith('"'))) {
            open = joined
            continue
        }
        open = null
        out += if (quote == null) joined else quote.dropLast(1) + joined.substring(quote.length, joined.length - 1)
    }
    open?.let { out += it.replaceFirst("\"", "") }
    return out
}

private fun ParsedLookupArgs.addonFlag(token: String, here: FlagHere): ParsedLookupArgs? {
    val colon = token.indexOf(':')
    if (colon <= 0) return null
    val [flag, _] = Extensions.live.flags[token.substring(0, colon).lowercase()] ?: return null
    val parsed = try {
        flag.parse(FlagInput(token.substring(colon + 1), here.world, here.player))
    } catch (failure: Exception) {
        Telemetry.error(failure)
        Res.Err(said(failure.messageOrName()))
    }
    return when (parsed) {
        is Res.Ok -> copy(parts = parts + parsed.value)
        is Res.Err -> copy(errors = errors + tr("common.invalid_value", "token" to token, "reason" to parsed.error))
    }
}

private fun ParsedLookupArgs.within(window: TimeExpr): ParsedLookupArgs =
    copy(since = later(since, window.since), until = earlier(until, window.until))

private fun later(a: Long?, b: Long?): Long? = if (a == null) b else if (b == null) a else maxOf(a, b)

private fun earlier(a: Long?, b: Long?): Long? = if (a == null) b else if (b == null) a else minOf(a, b)
