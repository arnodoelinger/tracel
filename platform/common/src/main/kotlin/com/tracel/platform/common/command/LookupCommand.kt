package com.tracel.platform.common.command

import com.tracel.platform.common.command.flag.pageOf
import com.tracel.platform.common.command.lookup.Lookups
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.common.command.tree.Takes
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.util.text.send
import com.tracel.platform.common.util.text.usage
import com.tracel.platform.common.util.text.words

/**
 * `/tracel lookup`: what happened, page by page.
 */
public class LookupCommand(private val lookups: Lookups) {
    public val branch: Branch = command("lookup", Permission.LOOKUP) {
        run { it.caller.usage("lookup") }
        argument("flags", Takes.THE_REST, lookups::suggest) { run { lookup(it.caller, it.words("flags")) } }
    }

    private fun lookup(caller: Caller, tokens: List<String>) {
        val page = tokens.firstNotNullOfOrNull(::turned)
        val last = lookups.desk.last(caller)
        val aboutLast = "#export" in tokens || "#refresh" in tokens || tokens.size == 1 && page != null
        when {
            !aboutLast -> lookups.search(caller, lookups.read(caller, "lookup", tokens))
            last == null -> caller.send("lookup.no_search")
            "#export" in tokens -> lookups.desk.export(caller)
            "#refresh" in tokens -> {
                val typed = words(last.command)
                val again = lookups.read(caller, typed.first(), typed.drop(1))
                lookups.search(
                    caller,
                    again.copy(
                        page = page ?: 1,
                        anchor = last.anchor,
                        turnings = last.turnings,
                    ),
                )
            }

            else -> lookups.desk.turn(caller, page ?: 1)
        }
    }

    private fun turned(token: String): Int? =
        if (token.startsWith("p:") || token.startsWith("page:")) pageOf(token.substringAfter(':')) else null
}
