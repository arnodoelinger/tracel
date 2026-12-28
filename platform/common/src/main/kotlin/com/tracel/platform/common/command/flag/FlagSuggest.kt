package com.tracel.platform.common.command.flag

import com.tracel.api.addon.FlagInput
import com.tracel.platform.common.command.preset.Preset
import com.tracel.platform.common.command.preset.PresetStore
import com.tracel.platform.common.command.tree.AddonFlag
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.GameServer
import com.tracel.platform.common.command.tree.Suggestion
import com.tracel.platform.common.command.tree.starting
import com.tracel.platform.common.util.text.rank
import com.tracel.platform.common.util.text.splitTrailing
import com.tracel.platform.common.util.text.tr
import net.kyori.adventure.text.Component

private val PAST = times("suggest.past")
private val AGO = times("suggest.ago")
private val AROUND = listOf("block", "chunk").map { noun ->
    Measure(noun.take(1)) { tr("suggest.around.$noun", "count" to it) }
}

private val TIMES = listOf("10s", "30s", "1m", "5m", "10m", "30m", "1h", "3h", "6h", "12h", "1d", "3d", "7d")
private val RADII = listOf("4b", "8b", "16b", "32b", "64b", "128b", "1c", "2c", "4c", "8c")
private val AMOUNT = Regex("""((?:\d+[smhdw])*)(\d+)([a-z]?)""")
private val DURATION = Regex("""(?:\d+[smhdw])+""")

private const val PRESETS_SHOWN = 5
private const val WORDS_SHOWN = 30

/**
 * What tab completion picks from.
 */
public data class SuggestLists(
    val onlinePlayers: List<String> = emptyList(),
    val worldNames: List<String> = emptyList(),
    val actionNames: List<String> = Actions.NAMES,
    val itemNames: List<String> = emptyList(),
    val blockNames: List<String> = emptyList(),
    val entityNames: List<String> = emptyList(),
    val regions: (typed: String) -> List<String> = { emptyList() },
    val presets: List<Preset> = emptyList(),
    val addons: Collection<AddonFlag> = emptyList(),
    val caller: Caller? = null,
    val worldgen: Boolean = false,
)

/**
 * What [caller] may be offered on this server.
 */
public fun GameServer.lists(caller: Caller, presets: PresetStore? = null): SuggestLists = SuggestLists(
    onlinePlayers = players.sortedWith(String.CASE_INSENSITIVE_ORDER),
    worldNames = worlds,
    itemNames = items,
    blockNames = blocks,
    entityNames = entities,
    regions = { typed -> regions(caller, typed) },
    presets = presets?.visibleTo(caller.uuid).orEmpty(),
    addons = flags,
    caller = caller,
)

/**
 * Tab completion for a [line] of flags.
 */
public fun suggestFlags(profile: FlagProfile, line: String, lists: SuggestLists): List<Suggestion> {
    val [previous, current] = splitTrailing(line)
    val typed = current.lowercase()
    val before = previous.map { it.lowercase() }
    val addons = lists.addons.filter { addon -> before.none { it.startsWith("${addon.flag.name}:") } }

    addons.firstOrNull { typed.startsWith("${it.flag.name}:") }?.let { return it.values(current.substringAfter(':'), lists.caller) }

    val used = before.mapNotNull { flagOf(it)?.first?.group }.toSet()
    val free = FLAGS.filter { it.accepts(profile) && it.group !in used && it.against !in used }
    val [flag, name] = flagOf(typed) ?: (null to "")
    if (flag != null && flag in free && !flag.isSwitch) {
        val fitting = if (profile != FlagProfile.ROLLBACK) lists
        else lists.copy(actionNames = lists.actionNames.filter(Actions::leavesTraces), worldgen = true)
        return flag.offer?.invoke(name, current.substring(name.length), fitting).orEmpty()
    }

    fun own(choices: List<Flag>) = choices.flatMap { choice ->
        val names = if (typed.isEmpty()) choice.names.take(1) else choice.names.filter { it.startsWith(typed) }
        names.map { Suggestion(it, tr("suggest.flag.${choice.tip}")) }
    }

    val [switches, valued] = free.partition { it.isSwitch }
    val added = addons.map { Suggestion("${it.flag.name}:", it.tooltip()) }.starting(typed)
    // A preset made of presets would have to be read in the right order
    val presets = if (profile == FlagProfile.PRESET) emptyList() else {
        val all = lists.presets.map { (val name1 = name, val text) -> Suggestion("@$name1", Component.text(text)) }
        if (typed.isEmpty()) all.take(PRESETS_SHOWN) else all.starting(typed)
    }
    return buildList {
        addAll(own(switches))
        addAll(presets)
        addAll(own(valued))
        addAll(added)
    }
}

/**
 * [names] for the last value of the comma list [typed], without the ones already in it.
 */
internal fun offerList(
    flag: String,
    typed: String,
    names: List<String>,
    pick: (List<String>, String) -> List<String> = ::rank,
    tooltip: (String) -> Component,
): List<Suggestion> {
    val done = typed.substringBeforeLast(',', "")
    val last = typed.substringAfterLast(',')
    val taken = done.split(',').map { it.removePrefix(NOT) }
    val before = flag + (if (',' in typed) "$done," else "") + (if (last.startsWith(NOT)) NOT else "")
    return pick(names.filter { it !in taken }, last.removePrefix(NOT)).map { Suggestion("$before$it", tooltip(it)) }
}

internal fun offerActions(flag: String, typed: String, names: List<String>): List<Suggestion> {
    val blank = typed.substringAfterLast(',').removePrefix(NOT).isEmpty()
    return offerList(
        flag = flag,
        typed = typed,
        names = if (blank) names.filter { it in Actions.MAIN_NAMES } else names,
        pick = { all, last ->
            val [starting, others] = all.partition { it.trimStart('+', '-').startsWith(last, true) || it.startsWith(last) }
            starting + others.filter { it.contains(last, true) }
        },
        tooltip = Actions::tip,
    )
}

internal fun offerTime(flag: String, typed: String, worldgen: Boolean): List<Suggestion> {
    val window = flag == "t:" || flag == "time:"
    val days = if (!window) emptyList() else listOfNotNull("today", "yesterday", "forever", WORLDGEN.takeIf { worldgen }).map { Suggestion("$flag$it", tr("suggest.$it")) }
    val needle = typed.lowercase()
    val units = if (window) PAST else AGO

    fun whole(text: String): Suggestion? =
        spanOf(text)?.let { Suggestion("$flag$text", tr(if (window) "suggest.past" else "suggest.ago", "span" to it)) }

    val exact = if (DURATION matches needle) listOfNotNull(whole(needle)) else {
        amounts(flag, needle, units).map { if (needle.any(Char::isLetter)) whole(it.text.removePrefix(flag)) ?: it else it }
    }
    return (exact + usual(flag, TIMES, units).plus(days).starting(flag + needle)).distinctBy { it.text }
}

internal fun offerScope(flag: String, typed: String, lists: SuggestLists): List<Suggestion> {
    val needle = typed.lowercase()
    val exact = if (AMOUNT.matchEntire(needle)?.groupValues?.get(1).isNullOrEmpty()) amounts(flag, needle, AROUND) else emptyList()
    val words = buildList {
        listOf("block", "chunk", "server").mapTo(this) { it to tr("suggest.scope_$it") }
        lists.worldNames.mapTo(this) { it to tr("suggest.scope_world", "name" to it) }
        lists.regions(typed).mapTo(this) { it to tr("suggest.scope_region", "name" to it) }
    }
    val tips = words.toMap()
    val places = rank(words.map { it.first }, typed, WORDS_SHOWN).map { Suggestion("$flag$it", tips[it]) }
    return buildList {
        addAll(exact)
        addAll(usual(flag, RADII, AROUND).starting(flag + needle))
        addAll(places)
    }.distinctBy { it.text }
}

private fun AddonFlag.tooltip(): Component =
    if (flag.description.isBlank()) tr("suggest.flag.addon", "addon" to addon) else Component.text(flag.description)

private fun AddonFlag.values(typed: String, caller: Caller?): List<Suggestion> {
    val names = try {
        flag.suggest(FlagInput(typed, caller?.place?.world, caller?.uuid))
    } catch (_: Exception) {
        emptyList()
    }
    return rank(names, typed).map { Suggestion("${flag.name}:$it", tooltip()) }
}

private fun times(key: String) = listOf("second", "minute", "hour", "day", "week").map { noun ->
    Measure(noun.take(1)) { tr(key, "span" to tr("suggest.span.$noun", "count" to it)) }
}

private fun amounts(flag: String, typed: String, units: List<Measure>): List<Suggestion> {
    val [head, digits, unit] = AMOUNT.matchEntire(typed)?.destructured ?: return emptyList()
    val amount = digits.toLongOrNull()?.takeIf { it > 0 } ?: return emptyList()
    return units.filter { it.suffix.startsWith(unit) && it.fits(amount) }
        .map { Suggestion("$flag$head$digits${it.suffix}", it.describe(amount)) }
}

private fun Measure.fits(amount: Long): Boolean = when {
    this !in AROUND -> true
    suffix == "b" -> amount <= ScopeLimits.MAX_BLOCK_RADIUS
    else -> amount <= ScopeLimits.MAX_CHUNK_RADIUS
}

private fun usual(flag: String, values: List<String>, units: List<Measure>): List<Suggestion> = values.map { value ->
    val unit = units.first { it.suffix == value.takeLast(1) }
    Suggestion("$flag$value", unit.describe(value.dropLast(1).toLong()))
}

private class Measure(val suffix: String, val describe: (Long) -> Component)
