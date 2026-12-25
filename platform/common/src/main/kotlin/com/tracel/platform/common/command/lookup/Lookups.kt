package com.tracel.platform.common.command.lookup

import com.tracel.platform.common.command.flag.Asked
import com.tracel.platform.common.command.flag.FlagProfile
import com.tracel.platform.common.command.flag.LookupScope
import com.tracel.platform.common.command.flag.ParsedLookupArgs
import com.tracel.platform.common.command.flag.ScopeLimits
import com.tracel.platform.common.command.flag.lists
import com.tracel.platform.common.command.flag.lookup
import com.tracel.platform.common.command.flag.suggestFlags
import com.tracel.platform.common.command.preset.PresetStore
import com.tracel.platform.common.command.preset.parse
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.GameServer
import com.tracel.platform.common.command.tree.Suggestion
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.util.text.asReason
import com.tracel.platform.common.util.text.badFlags
import com.tracel.platform.common.util.units.MILLIS_PER_MINUTE

private const val NEAR_WINDOW = 15 * MILLIS_PER_MINUTE

/**
 * What `lookup` and `near` do alike: read the flags, then ask the [desk].
 */
public class Lookups(
    internal val desk: LookupDesk,
    private val presets: PresetStore,
    private val server: GameServer,
) {
    /**
     * Flags of a lookup that go on from what is [typed].
     */
    internal fun suggest(caller: Caller, typed: String): List<Suggestion> =
        suggestFlags(FlagProfile.LOOKUP, typed, server.lists(caller, presets))

    /**
     * [tokens] of the command [name]. Keeps them as typed, without the page,
     * so that they can be run again.
     */
    internal fun read(caller: Caller, name: String, tokens: List<String>): ParsedLookupArgs {
        val command = listOf(name) + tokens.filterNot { it.startsWith("p:") || it.startsWith("page:") }
        val parsed = presets.parse(tokens, caller, server.flags).copy(command = command.joinToString(" "))
        return if (name == "near") parsed.near() else parsed
    }

    /**
     * Looks up what [parsed] asks for, or says what is wrong with it.
     */
    internal fun search(caller: Caller, parsed: ParsedLookupArgs) {
        when (val asked = server.lookup(caller, parsed)) {
            is Asked.Refused -> caller.badFlags("lookup.failed", asked.reasons.asReason(), "lookup")
            is Asked.Ready -> {
                Telemetry.flags(Telemetry.LOOKUP_FLAGS, parsed)
                desk.search(caller, asked.query, parsed.copy(anchor = asked.center))
            }
        }
    }
}

// These flags with the place and the time of near where they name none
private fun ParsedLookupArgs.near(): ParsedLookupArgs = copy(
    since = since ?: (System.currentTimeMillis() - NEAR_WINDOW).takeIf { until == null },
    scope = scope ?: LookupScope.Blocks(ScopeLimits.nearRadius).takeIf { world == null && !everywhere },
)
