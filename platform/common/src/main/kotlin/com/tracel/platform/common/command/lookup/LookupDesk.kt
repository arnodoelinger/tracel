package com.tracel.platform.common.command.lookup

import com.tracel.api.history.HistoryQuery
import com.tracel.platform.common.command.flag.ParsedLookupArgs
import com.tracel.platform.common.command.tree.Caller

/**
 * The searches of a platform: it keeps the last one of every caller and shows its pages.
 */
public interface LookupDesk {
    /**
     * What [caller] looked up last, `null` if nothing.
     */
    public fun last(caller: Caller): ParsedLookupArgs?

    /**
     * Looks up [query] and answers with the page [parsed] asks for.
     */
    public fun search(caller: Caller, query: HistoryQuery, parsed: ParsedLookupArgs)

    /**
     * Turns the last search of [caller] to [page].
     */
    public fun turn(caller: Caller, page: Int)

    /**
     * Puts the whole last search of [caller] where it can be read outside the game.
     */
    public fun export(caller: Caller)
}
