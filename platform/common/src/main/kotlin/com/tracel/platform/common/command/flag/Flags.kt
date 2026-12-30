package com.tracel.platform.common.command.flag

import com.tracel.api.addon.FlagInput
import com.tracel.api.addon.QueryPart
import com.tracel.api.history.HistoryQuery
import com.tracel.api.result.Result
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import com.tracel.engine.common.io.messageOrName
import com.tracel.platform.common.command.tree.AddonFlag
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.Suggestion
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.util.text.said
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.units.parseDuration
import net.kyori.adventure.text.Component

private val EVERY = setOf(FlagProfile.LOOKUP, FlagProfile.ROLLBACK)
private val LOOKUPS = setOf(FlagProfile.LOOKUP)
private val ROLLBACKS = setOf(FlagProfile.ROLLBACK)
private val QUOTED = listOf("contains:\"", "c:\"", "name:\"", "n:\"")

/**
 * Every flag there is, in the order they are offered.
 */
internal val FLAGS: List<Flag> = listOf(
    switch("preview", FlagGroup.PREVIEW, ROLLBACKS) { copy(preview = true) },
    switch("each", FlagGroup.EACH, LOOKUPS) { copy(each = true) },
    switch("all", FlagGroup.NATURAL, LOOKUPS) { copy(natural = true, all = true) },
    switch("natural", FlagGroup.NATURAL, LOOKUPS) { copy(natural = true) },
    switch(
        name = "blocks",
        group = FlagGroup.BLOCKS,
        against = FlagGroup.ITEMS,
    ) { copy(structureOnly = true) },
    switch(
        name = "items",
        group = FlagGroup.ITEMS,
        against = FlagGroup.BLOCKS,
    ) { copy(materialOnly = true) },
    switch("explosion", FlagGroup.EXPLOSION) { copy(actions = actions + "explosion") },
    switch("wide", FlagGroup.WIDE) { copy(horizontalOnly = true) },
    switch("strict", FlagGroup.STRICT, ROLLBACKS) { copy(strict = true) },
    switch("confirm", FlagGroup.CONFIRM, ROLLBACKS) { copy(confirmed = true) },
    Flag(
        names = listOf("t:", "time:", "after:", "before:"),
        tip = "time",
        group = FlagGroup.TIME,
        profiles = EVERY,
        offer = { name, typed, lists -> offerTime(name, typed, lists.worldgen) },
        read = { window() },
    ),
    Flag(
        names = listOf("s:", "scope:"),
        tip = "scope",
        group = FlagGroup.SCOPE,
        profiles = EVERY,
        offer = ::offerScope,
        read = { args.withScope(value) },
    ),
    Flag(
        names = listOf("u:", "user:"),
        tip = "user",
        group = FlagGroup.USERS,
        profiles = EVERY,
        offer = { name, typed, lists -> offerList(name, typed, lists.onlinePlayers) { tr("suggest.player", "name" to it) } },
        read = {
            list { wanted, not -> copy(users = users + wanted, notUsers = notUsers + not) }.takeIf { namesSomething() }
        },
    ),
    Flag(
        names = listOf("a:", "action:"),
        tip = "action",
        group = FlagGroup.ACTION,
        profiles = EVERY,
        offer = { name, typed, lists -> offerActions(name, typed, lists.actionNames) },
        read = {
            list { wanted, not ->
                val moments = Actions.INVENTORY in wanted || Actions.ENDER_CHEST in wanted
                copy(actions = actions + wanted, notActions = notActions + not, each = each || moments)
            }
        },
    ),
    material("b:", "block:", "block") { it.blockNames },
    material("i:", "item:", "item") { it.itemNames },
    Flag(
        names = listOf("e:", "entity:"),
        tip = "entity",
        group = FlagGroup.ENTITY,
        profiles = EVERY,
        offer = { name, typed, lists -> offerList(name, typed, lists.entityNames) { tr("suggest.entity", "name" to it) } },
        read = { list { wanted, not -> copy(entities = entities + wanted, notEntities = notEntities + not) } },
    ),
    text("n:", "name:", "name", FlagGroup.NAME) { copy(name = it) },
    text("c:", "contains:", "text", FlagGroup.TEXT) { copy(text = it) },
    // Nobody types it, the arrows under a page do
    Flag(
        names = listOf("p:", "page:"),
        tip = "page",
        group = FlagGroup.PAGE,
        profiles = emptySet(),
        read = { pageOf(value)?.let { args.copy(page = it) } },
    ),
)

/**
 * In front of a value: everything but that.
 */
internal const val NOT: String = "!"

/**
 * The page `p:last` asks for.
 */
public const val LAST_PAGE: Int = Int.MAX_VALUE

/**
 * What the flags of a command said, before any name in them was looked up.
 */
public data class ParsedLookupArgs(
    val users: Set<String> = emptySet(),
    val items: Set<String> = emptySet(),
    val text: String? = null,
    val name: String? = null,
    val entities: Set<String> = emptySet(),
    val notUsers: Set<String> = emptySet(),
    val notItems: Set<String> = emptySet(),
    val notEntities: Set<String> = emptySet(),
    val notActions: Set<String> = emptySet(),
    val actions: Set<String> = emptySet(),
    val since: Long? = null,
    val until: Long? = null,
    val worldgen: Boolean = false,
    val scope: LookupScope? = null,
    val world: String? = null,
    val everywhere: Boolean = false,
    val horizontalOnly: Boolean = false,
    val preview: Boolean = false,
    val structureOnly: Boolean = false,
    val materialOnly: Boolean = false,
    val strict: Boolean = false,
    val confirmed: Boolean = false,
    val natural: Boolean = false,
    val turnings: Boolean = false,
    val all: Boolean = false,
    val each: Boolean = false,
    val page: Int = 1,
    val anchor: BlockPlace? = null,
    val command: String = "",
    val errors: List<Component> = emptyList(),
    val parts: List<QueryPart> = emptyList(),
) {
    /**
     * [query] cut down to what the flags of addons ask for.
     */
    internal fun narrow(query: HistoryQuery): HistoryQuery =
        parts.fold(query) { narrowed, part -> narrowed.with(part::narrow) }

    /**
     * [this] with what it does not say taken from [preset]. A yes is not: it has to be typed.
     */
    internal fun filledFrom(preset: ParsedLookupArgs): ParsedLookupArgs {
        val timed = since != null || until != null
        return copy(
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
            since = if (timed) since else preset.since,
            until = if (timed) until else preset.until,
            worldgen = if (timed) worldgen else preset.worldgen,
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
            errors = errors + preset.errors,
            parts = parts + preset.parts,
        )
    }
}

/**
 * Whose flags a command takes.
 */
public enum class FlagProfile {
    LOOKUP,
    ROLLBACK,
    PRESET,
}

/**
 * Names an addon may not take for a flag of its own.
 */
public fun builtInFlags(): Set<String> =
    FLAGS.filterNot { it.isSwitch }.flatMapTo(HashSet()) { flag -> flag.names.map { it.removeSuffix(":") } }

/**
 * The page [value] names, or `null` if it is no page.
 */
public fun pageOf(value: String): Int? =
    if (value.equals("last", ignoreCase = true)) LAST_PAGE else value.toIntOrNull()?.takeIf { it >= 1 }

/**
 * Reads the flags in [tokens], as typed by [caller], with the ones [addons] brought.
 */
public fun parseLookupArgs(
    tokens: List<String>,
    nowMillis: Long,
    addons: Collection<AddonFlag> = emptyList(),
    caller: Caller? = null,
): ParsedLookupArgs = joinQuoted(tokens).fold(ParsedLookupArgs()) { args, token ->
    val [flag, name] = flagOf(token) ?: return@fold args.withAddon(token, addons, caller)
    flag.read(
        Said(
            args = args,
            name = name,
            value = token.removePrefix(name),
            now = nowMillis,
        ),
    ) ?: args.wrong(token)
}

/**
 * What a search still needs to be told: how far back, and where.
 */
public fun missingBounds(parsed: ParsedLookupArgs): List<Component> = buildList {
    if (parsed.since == null) add(tr("common.reason.need_time"))
    val placed = parsed.scope != null || parsed.world != null || parsed.everywhere ||
            parsed.narrow(HistoryQuery()).area != LookupArea.Server
    if (!placed) add(tr("common.reason.need_scope"))
}

/**
 * The flag [token] starts with, and how it was written.
 */
internal fun flagOf(token: String): Pair<Flag, String>? = FLAGS.firstNotNullOfOrNull { flag ->
    flag.names.firstOrNull { if (flag.isSwitch) token == it else token.startsWith(it) }?.let { flag to it }
}

private fun switch(
    name: String,
    group: FlagGroup,
    profiles: Set<FlagProfile> = EVERY,
    against: FlagGroup? = null,
    set: ParsedLookupArgs.() -> ParsedLookupArgs,
) = Flag(
    names = listOf("#$name"),
    tip = name,
    group = group,
    profiles = profiles,
    against = against,
    read = { args.set() },
)

private fun material(
    short: String,
    long: String,
    tip: String,
    names: (SuggestLists) -> List<String>,
) = Flag(
    names = listOf(short, long),
    tip = tip,
    group = FlagGroup.MATERIAL,
    profiles = EVERY,
    offer = { name, typed, lists -> offerList(name, typed, names(lists)) { tr("suggest.$tip", "name" to it) }.take(30) },
    read = { list { wanted, not -> copy(items = items + wanted, notItems = notItems + not) } },
)

private fun text(
    short: String,
    long: String,
    tip: String,
    group: FlagGroup,
    set: ParsedLookupArgs.(String) -> ParsedLookupArgs,
) = Flag(
    names = listOf(short, long),
    tip = tip,
    group = group,
    profiles = EVERY,
    read = { if (value.isBlank()) null else args.set(value) },
)

private fun ParsedLookupArgs.wrong(token: String) = copy(errors = errors + tr("common.invalid", "token" to token))

private fun ParsedLookupArgs.withAddon(token: String, addons: Collection<AddonFlag>, caller: Caller?): ParsedLookupArgs {
    val name = token.substringBefore(':', "").lowercase()
    val flag = addons.firstOrNull { name.isNotEmpty() && it.flag.name == name }?.flag ?: return wrong(token)
    val parsed = try {
        flag.parse(FlagInput(token.substringAfter(':'), caller?.place?.world, caller?.uuid))
    } catch (failure: Exception) {
        Telemetry.error(failure)
        Result.Error(said(failure.messageOrName()))
    }
    return when (parsed) {
        is Result.Ok -> copy(parts = parts + parsed.value)
        is Result.Error -> copy(errors = errors + tr("common.invalid_value", "token" to token, "reason" to parsed.error))
    }
}

// A quoted value has spaces in it, so it came in as several tokens
private fun joinQuoted(tokens: List<String>): List<String> {
    val out = ArrayList<String>(tokens.size)
    var open: String? = null
    for (token in tokens) {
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

// Flags of one group are not asked for twice
internal enum class FlagGroup {
    USERS,
    TIME,
    SCOPE,
    MATERIAL,
    ENTITY,
    ACTION,
    TEXT,
    NAME,
    PAGE,
    BLOCKS,
    ITEMS,
    EXPLOSION,
    NATURAL,
    EACH,
    WIDE,
    PREVIEW,
    STRICT,
    CONFIRM,
}

/**
 * One flag: how it is written, who takes it, what it means and what to offer after it.
 *
 * [read] gives `null` for a value that makes no sense.
 */
internal class Flag(
    val names: List<String>,
    val tip: String,
    val group: FlagGroup,
    val profiles: Set<FlagProfile>,
    val against: FlagGroup? = null,
    val offer: ((name: String, typed: String, lists: SuggestLists) -> List<Suggestion>)? = null,
    val read: Said.() -> ParsedLookupArgs?,
) {
    val isSwitch: Boolean get() = names.first().startsWith("#")

    /**
     * Whether [profile] takes this flag.
     */
    fun accepts(profile: FlagProfile): Boolean =
        if (profile == FlagProfile.PRESET) profiles.isNotEmpty() && group != FlagGroup.CONFIRM else profile in profiles
}

internal class Said(val args: ParsedLookupArgs, val name: String, val value: String, val now: Long) {
    /**
     * Whether the list holds a name at all, `,` and a lone `!` being none.
     */
    fun namesSomething(): Boolean = value.split(',').any { it.removePrefix(NOT).isNotBlank() }

    /**
     * `a,b,!c`: what is wanted, and what is not.
     */
    fun list(change: ParsedLookupArgs.(wanted: List<String>, not: List<String>) -> ParsedLookupArgs): ParsedLookupArgs {
        val [not, wanted] = value.split(',').filter(String::isNotBlank).partition { it.startsWith(NOT) }
        return args.change(wanted, not.map { it.removePrefix(NOT) }.filter(String::isNotBlank))
    }

    /**
     * The span of time it names, `null` if it is none.
     */
    fun window(): ParsedLookupArgs? {
        (val since, val until) = when (name) {
            "after:" -> parseDuration(value)?.let { Window(now - it, null) }
            "before:" -> parseDuration(value)?.let { Window(null, now - it) }
            else -> parseWindow(value, now)
        } ?: return null
        return args.copy(
            since = listOfNotNull(args.since, since).maxOrNull(),
            until = listOfNotNull(args.until, until).minOrNull(),
            worldgen = args.worldgen || value == WORLDGEN,
        )
    }
}
