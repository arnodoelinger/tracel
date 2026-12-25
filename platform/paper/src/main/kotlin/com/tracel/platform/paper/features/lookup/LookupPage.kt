package com.tracel.platform.paper.features.lookup

import com.tracel.platform.common.util.text.button
import com.tracel.platform.common.util.text.card
import com.tracel.platform.common.util.text.joined
import com.tracel.platform.common.util.text.send
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.paper.features.lookup.line.ChangeLinePresenter
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import java.net.URI

/**
 * Shows one page of [search].
 */
internal fun Audience.page(view: LookupSearch.View, search: LookupSearch) {
    if (view.rows.isEmpty()) return send("lookup.no_matches")

    val now = System.currentTimeMillis()
    if (!search.flushed) send("lookup.not_flushed")
    send("lookup.headline", "page" to view.page, "total" to view.total)
    sendMessage(Component.empty())
    view.rows.forEach { sendMessage(ChangeLinePresenter.row(it, now)) }
    if (search.parsed.command.isEmpty()) return
    sendMessage(Component.empty())
    sendMessage(footer(view))
}

/**
 * Where the export of [lines] went: a link to open, or to copy and send on.
 */
internal fun Audience.exported(link: URI, lines: Int) = card(
    tr("lookup.export.done"),
    tr("lookup.export.lines", "lines" to lines),
    Component.empty(),
    listOf(
        button("lookup.export.button.open", ClickEvent.openUrl(link.toString())),
        button("lookup.export.button.copy", ClickEvent.copyToClipboard(link.toString())),
    ).joined(" "),
)

private fun footer(view: LookupSearch.View): Component {
    fun does(key: String, flags: String, hover: Component) = tr("lookup.button.$key")
        .clickEvent(ClickEvent.runCommand("/tracel lookup $flags"))
        .hoverEvent(HoverEvent.showText(hover))

    fun turn(key: String, page: Int) = does(key, "p:$page", tr("lookup.hover.page", "page" to page))

    val page = view.page
    val arrows = if (view.total == 1) emptyList() else listOf(
        turn("back", if (page > 1) page - 1 else view.total),
        turn("next", if (view.more) page + 1 else 1),
    )
    val export = does("export", "#export", tr("lookup.hover.export"))
    val refresh = does("refresh", "#refresh p:$page", tr("lookup.hover.refresh"))
    return (arrows + export + refresh).joined(" ")
}
