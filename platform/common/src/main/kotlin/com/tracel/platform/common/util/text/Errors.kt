package com.tracel.platform.common.util.text

import com.tracel.api.admin.AdminError
import com.tracel.api.history.HistoryReadError
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component

/**
 * Why the history could not be read.
 */
public fun HistoryReadError.describe(): String = said(
    when (this) {
        HistoryReadError.NotFound -> "nothing found"
        is HistoryReadError.Unsupported -> reason
        is HistoryReadError.Failed -> message
    },
)

/**
 * What went wrong, in words.
 */
internal fun AdminError.describe(): String = said(
    when (this) {
        is AdminError.Failed -> message
        is AdminError.Denied -> "no access to $folder"
        is AdminError.NoSuchFile -> "no file $name"
        is AdminError.BadName -> "$name is not a snapshot"
        AdminError.Busy -> "busy"
        AdminError.Revoked -> "revoked"
        AdminError.Stopped -> "stopped"
        AdminError.NoSpace -> "no space left"
        AdminError.NoSource -> "no database found"
        AdminError.NoRoom -> "no room"
    },
)

/**
 * Says what went wrong with the store, and what to do about it.
 */
internal fun Audience.failed(title: String, error: AdminError) {
    val [reason, hint] = when (error) {
        AdminError.Busy -> return say(tr("common.busy"))
        is AdminError.Denied -> tr("common.reason.denied", "folder" to error.folder) to "common.hint.denied"
        AdminError.NoSpace -> tr("common.reason.no_space") to "common.hint.no_space"
        is AdminError.NoSuchFile -> tr("import.reason.missing", "file" to error.name) to "import.hint.missing"
        is AdminError.BadName -> tr("import.reason.bad_name", "file" to error.name) to "import.hint.bad_name"
        else -> Component.text(error.describe()) to "common.hint.unknown"
    }
    failed(title, reason, tr(hint))
}
