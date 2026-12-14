package com.tracel.platform.paper.command.action.support

import com.tracel.api.history.HistoryReadError
import com.tracel.platform.paper.util.text.said

/**
 * What a failed read says, the way a failure is told to the sender.
 */
internal fun HistoryReadError.describe(): String = said(
    when (this) {
        HistoryReadError.NotFound -> "nothing found"
        is HistoryReadError.Unsupported -> reason
        is HistoryReadError.Failed -> message
    },
)
