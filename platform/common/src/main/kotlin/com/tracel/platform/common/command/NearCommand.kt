package com.tracel.platform.common.command

import com.tracel.platform.common.command.lookup.Lookups
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.common.command.tree.Takes
import com.tracel.platform.common.command.tree.command

/**
 * `/tracel near`: what happened around the caller a moment ago.
 */
public fun nearCommand(lookups: Lookups): Branch = command("near", Permission.NEAR) {
    run { lookups.search(it.caller, lookups.read(it.caller, "near", emptyList())) }
    argument("flags", Takes.THE_REST, lookups::suggest) {
        run { lookups.search(it.caller, lookups.read(it.caller, "near", it.words("flags"))) }
    }
}
