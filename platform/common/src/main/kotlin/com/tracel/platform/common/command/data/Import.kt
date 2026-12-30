package com.tracel.platform.common.command.data

import com.tracel.api.admin.Admin
import com.tracel.api.admin.AdminError
import com.tracel.api.admin.ImportControl
import com.tracel.api.result.Result
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.Suggestion
import com.tracel.platform.common.command.tree.Takes
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.command.tree.starting
import com.tracel.platform.common.util.text.card
import com.tracel.platform.common.util.text.confirmFooter
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.info
import com.tracel.platform.common.util.text.rowsLine
import com.tracel.platform.common.util.text.send
import com.tracel.platform.common.util.text.sizeLine
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.text.usage
import net.kyori.adventure.text.Component
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * `/tracel data import`: an export put in place of the history there is.
 */
internal class Import(private val scope: CoroutineScope, private val admin: Admin) {
    private val importing = AtomicReference(Stage.IDLE)

    val branch: Branch = command("import") {
        run { it.caller.usage("data import") }
        word("#stop", "import_stop") { run { stop(it.caller) } }
        argument("file", Takes.TEXT, { _, typed -> snapshots(admin.exportDirectory, typed) }) {
            run { preview(it.caller, it.text("file")) }
            word("#confirm", "import_confirm") { run { import(it.caller, it.text("file")) } }
        }
    }

    private enum class Stage {
        IDLE,
        CHECKING,
        STOPPING,
        REPLACING,
    }

    private fun preview(caller: Caller, file: String) {
        scope.launch {
            when (val found = admin.snapshot(file)) {
                is Result.Error -> caller.failed("import.failed", AdminError.BadName(file))
                is Result.Ok -> caller.card(
                    "import.preview.title",
                    tr("common.label.database", "file" to file),
                    sizeLine(caller.locale, found.value.bytes),
                    info(tr("import.preview.scope")),
                    Component.empty(),
                    confirmFooter("/tracel data import $file"),
                )
            }
        }
    }

    private fun import(caller: Caller, file: String) {
        val control = object : ImportControl {
            override fun stopRequested(): Boolean = importing.get() == Stage.STOPPING
            override fun commit(): Boolean = importing.compareAndSet(Stage.CHECKING, Stage.REPLACING)
        }
        scope.launch {
            var ours = false
            val done = try {
                admin.importSnapshot(file, control) {
                    ours = true
                    importing.set(Stage.CHECKING)
                    caller.send("import.start", "file" to file)
                }
            } finally {
                if (ours) importing.set(Stage.IDLE)
            }
            when (done) {
                is Result.Ok -> caller.card(
                    "import.done",
                    tr("common.label.database", "file" to done.value.file.fileName),
                    sizeLine(caller.locale, done.value.bytes),
                    rowsLine(caller.locale, done.value.rows),
                )

                is Result.Error if done.error == AdminError.Stopped -> caller.send("import.stopped")
                is Result.Error -> caller.failed("import.failed", done.error)
            }
        }
    }

    private fun stop(caller: Caller) {
        val _ = importing.compareAndSet(Stage.CHECKING, Stage.STOPPING)
        caller.send(
            when (importing.get()) {
                Stage.STOPPING -> "import.stop"
                Stage.REPLACING -> "import.too_late"
                else -> "import.not_running"
            },
        )
    }
}

/**
 * The exports in [folder] whose name starts with [typed].
 */
public fun snapshots(folder: Path, typed: String): List<Suggestion> = runCatching {
    Files.list(folder).use { files ->
        files.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".tracel") }.toList()
    }
}.getOrDefault(emptyList()).sortedBy { it.fileName.toString().lowercase() }.map { file ->
    val kib = runCatching { Files.size(file) / 1024 }.getOrNull()
    Suggestion(file.fileName.toString(), kib?.let { tr("suggest.snapshot_size", "kib" to it) } ?: tr("suggest.snapshot"))
}.starting(typed)
