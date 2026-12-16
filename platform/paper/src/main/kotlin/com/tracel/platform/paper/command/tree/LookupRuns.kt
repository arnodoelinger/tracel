package com.tracel.platform.paper.command.tree

import com.tracel.platform.paper.command.action.LookupAction
import com.tracel.platform.paper.command.args.lookup.FlagHere
import com.tracel.platform.paper.command.args.lookup.ParsedLookupArgs
import com.tracel.platform.paper.command.args.lookup.pageOf
import com.tracel.platform.paper.command.args.scope.LookupScope
import com.tracel.platform.paper.command.preset.PresetStore
import com.tracel.platform.paper.command.preset.parseWithPresets
import com.tracel.platform.paper.config.ScopeLimits
import com.tracel.platform.paper.util.text.send
import com.tracel.platform.paper.util.units.MILLIS_PER_MINUTE
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player

private const val NEAR_WINDOW = 15 * MILLIS_PER_MINUTE

/**
 * Runs the sender's last search again, on the page [flags] asks for.
 */
internal fun refresh(sender: CommandSender, flags: List<String>, store: PresetStore, lookup: LookupAction) {
    val [command, anchor] = lookup.last(sender) ?: return sender.send("lookup.no_search")
    val page =
        flags.firstNotNullOfOrNull { flag -> if (flag.startsWith("p:")) pageOf(flag.removePrefix("p:")) else null } ?: 1
    val words = tokens(command)
    val tokens = words.drop(1)
    val parsed =
        if (words.first() == "near") nearby(sender, tokens, store) else parsePresetted(sender, tokens, store)
    lookup.execute(sender, parsed.rerunnable(words.first(), tokens).copy(page = page, anchor = anchor))
}

/**
 * `/tracel near`: a lookup around the sender, over the last minutes unless [tokens] say otherwise.
 */
internal fun runNear(sender: CommandSender, tokens: List<String>, store: PresetStore, lookup: LookupAction) {
    lookup.execute(sender, nearby(sender, tokens, store).rerunnable("near", tokens))
}

private fun nearby(sender: CommandSender, tokens: List<String>, store: PresetStore): ParsedLookupArgs {
    val parsed = parsePresetted(sender, tokens, store)
    val now = System.currentTimeMillis()
    return parsed.copy(
        since = parsed.since ?: if (parsed.until == null) now - NEAR_WINDOW else null,
        scope = parsed.scope ?: if (parsed.world == null && !parsed.everywhere) LookupScope.Blocks(ScopeLimits.nearRadius) else null,
    )
}

/**
 * Parses [tokens] as lookup flags, with the sender's presets and the server's filled in.
 */
internal fun parsePresetted(sender: CommandSender, tokens: List<String>, store: PresetStore) = parseWithPresets(
    tokens,
    (sender as? Player)?.uniqueId,
    store,
    System.currentTimeMillis(),
    FlagHere((sender as? Player)?.world?.uid, (sender as? Player)?.uniqueId),
)

/**
 * These arguments with the command line that produced them, minus the page, so it can be run again.
 */
internal fun ParsedLookupArgs.rerunnable(name: String, tokens: List<String>) =
    copy(
        command = (listOf(name) + tokens.filterNot { it.startsWith("page:") || it.startsWith("p:") }).joinToString(
            " "
        )
    )

/**
 * A command line cut into its words.
 */
internal fun tokens(line: String): List<String> =
    line.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
