package com.tracel.platform.common.command.data

import com.tracel.api.admin.Admin
import com.tracel.api.admin.AdminError
import com.tracel.api.result.Result
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.util.text.button
import com.tracel.platform.common.util.text.card
import com.tracel.platform.common.util.text.confirmFooter
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.info
import com.tracel.platform.common.util.text.recordsLine
import com.tracel.platform.common.util.text.rowsLine
import com.tracel.platform.common.util.text.send
import com.tracel.platform.common.util.text.sizeLine
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.units.formatMib
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * `/tracel data export`: the whole history into one file.
 */
internal class Export(private val scope: CoroutineScope, private val admin: Admin) {
    private val exporting = Running("export")

    val branch: Branch = command("export") {
        run { preview(it.caller) }
        word("#confirm", "export_confirm") { run { export(it.caller) } }
        word("#stop", "export_stop") { run { exporting.stop(it.caller) } }
    }

    private fun preview(caller: Caller) {
        val size = admin.storeBytes
        val folder = generateSequence(admin.exportDirectory.toAbsolutePath()) { it.parent }.firstOrNull(Files::exists)
        val free = runCatching { Files.getFileStore(folder ?: admin.exportDirectory).usableSpace }.getOrDefault(0L)
        val about = tr(
            if (free < size) "export.confirm.low" else "export.confirm.info",
            "size" to formatMib(caller.locale, size),
            "free" to formatMib(caller.locale, free),
        )
        caller.card(
            "export.preview.title",
            info(about),
            Component.empty(),
            confirmFooter("/tracel data export", backup = false),
        )
    }

    private fun export(caller: Caller) {
        if (!exporting.start()) return caller.send("common.busy")
        caller.send("export.start")
        scope.launch {
            val done = try {
                admin.export(exporting::stopping)
            } finally {
                exporting.end()
            }
            (val rows, val bytes, val file1 = file, val oldest, val newest) = when (done) {
                is Result.Ok -> done.value
                is Result.Error if done.error == AdminError.Stopped -> return@launch caller.send("export.stopped")
                is Result.Error -> return@launch caller.failed("export.failed", done.error)
            }
            val file = file1.fileName.toString()
            val path = file1.toAbsolutePath().toString()
            caller.card(
                "export.done",
                tr("common.label.database", "file" to file),
                sizeLine(caller.locale, bytes),
                recordsLine(caller.locale, oldest, newest),
                rowsLine(caller.locale, rows),
                Component.empty(),
                button("export.button.file", ClickEvent.copyToClipboard(path), "path" to path)
                    .append(Component.space())
                    .append(button("export.button.import", ClickEvent.suggestCommand("/tracel data import $file"))),
            )
        }
    }
}
