package com.tracel.platform.common.command.rollback

import com.tracel.api.rollback.RollbackJobId
import com.tracel.platform.common.command.flag.Asked
import com.tracel.platform.common.command.flag.ParsedLookupArgs
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.Takes
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.tr
import net.kyori.adventure.text.Component
import java.util.concurrent.ConcurrentSkipListMap

private const val REMEMBERED = 100

/**
 * `/tracel rollback again`: a rollback that was undone, done once more by [repeat].
 */
internal class Again(
    private val nothing: () -> Component,
    private val repeat: (Caller, ParsedLookupArgs, Asked.Ready) -> Unit,
) {
    private val asked = ConcurrentSkipListMap<Long, Pair<ParsedLookupArgs, Asked.Ready>>()

    val branch: Branch = command("again") {
        argument("job", Takes.JOB) { run { again(it.caller, it.long("job")) } }
    }

    fun remember(job: RollbackJobId, parsed: ParsedLookupArgs, query: Asked.Ready) {
        asked[job.raw] = parsed to query
        while (asked.size > REMEMBERED) {
            val _ = asked.pollFirstEntry()
        }
    }

    fun knows(job: RollbackJobId): Boolean = job.raw in asked

    private fun again(caller: Caller, job: Long) {
        val [parsed, query] = asked[job]
            ?: return caller.failed("rollback.failed", tr("rollback.again.forgotten"), nothing())
        repeat(caller, parsed.copy(confirmed = true), query)
    }
}
