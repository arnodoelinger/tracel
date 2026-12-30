package com.tracel.platform.common.command.data

import com.tracel.api.admin.Admin
import com.tracel.api.admin.AdminError
import com.tracel.api.admin.MigrationOutcome
import com.tracel.api.admin.MigrationSource
import com.tracel.api.result.Result
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.util.text.card
import com.tracel.platform.common.util.text.confirmFooter
import com.tracel.platform.common.util.text.describe
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.info
import com.tracel.platform.common.util.text.recordsLine
import com.tracel.platform.common.util.text.rowsLine
import com.tracel.platform.common.util.text.send
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.text.tryHint
import com.tracel.platform.common.util.text.usage
import com.tracel.platform.common.util.units.formatCount
import com.tracel.platform.common.util.units.shortSpan
import net.kyori.adventure.text.Component
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * `/tracel data migrate`: the history of another plugin taken over.
 */
internal class Migrate(private val scope: CoroutineScope, private val admin: Admin) {
    private val migrating = Running("import.coreprotect")

    val branch: Branch = command("migrate") {
        run { it.caller.usage("data migrate") }
        word("coreprotect", "migrate_coreprotect") {
            run { preview(it.caller) }
            word("#confirm", "migrate_coreprotect_confirm") { run { migrate(it.caller) } }
            word("#stop", "migrate_coreprotect_stop") { run { migrating.stop(it.caller) } }
        }
    }

    /**
     * Takes the history of `CoreProtect` over.
     */
    fun migrate(caller: Caller) {
        val source = locate(caller) ?: return
        scope.launch {
            var ours = false
            var told = System.currentTimeMillis()
            val done = try {
                admin.migration.run(
                    source = source,
                    stop = migrating::stopping,
                    onStart = {
                        ours = migrating.start()
                        caller.send("import.coreprotect.start")
                    },
                    onWait = { caller.send("purge.waiting") },
                ) { rows, of ->
                    val now = System.currentTimeMillis()
                    if (now - told < PROGRESS_EVERY_MILLIS || rows >= of) return@run
                    told = now
                    caller.send(
                        "import.coreprotect.progress",
                        "percent" to (rows * 100 / of).toString(),
                        "done" to formatCount(caller.locale, rows),
                        "rows" to formatCount(caller.locale, of),
                    )
                }
            } finally {
                if (ours) migrating.end()
            }
            when (done) {
                is Result.Ok -> migrated(caller, done.value)
                is Result.Error if done.error == AdminError.Busy -> caller.send("common.busy")
                is Result.Error -> unmigrated(caller, done.error)
            }
        }
    }

    private fun preview(caller: Caller) {
        val source = locate(caller) ?: return
        scope.launch {
            (val rowsLeft, val span) = when (val got = admin.migration.outlook(source)) {
                is Result.Ok -> got.value
                is Result.Error -> return@launch unmigrated(caller, got.error)
            }
            val next = if (rowsLeft <= 0) arrayOf(tr("import.coreprotect.nothing_left")) else arrayOf(
                info(tr("import.coreprotect.scope")),
                Component.empty(),
                confirmFooter("/tracel data migrate coreprotect"),
            )
            caller.card(
                "import.coreprotect.title",
                tr("common.label.database", "file" to source),
                recordsLine(caller.locale, span?.first, span?.second),
                rowsLine(caller.locale, rowsLeft),
                Component.empty(),
                *next,
            )
        }
    }

    private fun locate(caller: Caller): MigrationSource? = when (val found = admin.migration.locate()) {
        is Result.Ok -> found.value
        is Result.Error -> {
            caller.failed(
                "import.failed", tr("import.coreprotect.reason.not_found"), tr("import.coreprotect.hint.not_found"),
            )
            null
        }
    }

    private fun migrated(caller: Caller, done: MigrationOutcome) {
        val skipped = tr("import.coreprotect.skipped", "count" to formatCount(caller.locale, done.skipped))
        caller.card(
            if (done.stopped) "import.coreprotect.paused" else "import.done",
            tr("import.coreprotect.taken", "count" to formatCount(caller.locale, done.taken)),
            recordsLine(caller.locale, done.oldest, done.newest),
            skipped.takeIf { done.skipped > 0 },
            tr("common.label.time", "time" to shortSpan(done.tookMillis)),
            tryHint(tr("import.coreprotect.hint.paused")).takeIf { done.stopped },
        )
    }

    private fun unmigrated(caller: Caller, error: AdminError) {
        val why = if (error == AdminError.NoRoom) "no_room" else "unreadable"
        caller.failed(
            "import.failed",
            tr("import.coreprotect.reason.$why", "reason" to error.describe()),
            tr("import.coreprotect.hint.$why"),
        )
    }

    companion {
        private const val PROGRESS_EVERY_MILLIS = 5_000L
    }
}
