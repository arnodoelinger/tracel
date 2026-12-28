package com.tracel.platform.common.lookup

import com.tracel.platform.common.command.flag.Actions
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.common.lookup.line.ChangeLinePresenter
import com.tracel.platform.common.lookup.line.LoggedLine
import com.tracel.platform.common.util.text.button
import com.tracel.platform.common.util.text.card
import com.tracel.platform.common.util.text.joined
import com.tracel.platform.common.util.text.send
import com.tracel.platform.common.util.text.tr
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import java.net.URI

private val PEEKS = listOf(Actions.INVENTORY, Actions.ENDER_CHEST)

private const val BEFORE_DEATH_MILLIS = 50L

/**
 * Shows one page of [search].
 */
internal fun Caller.page(view: LookupSearch.View, search: LookupSearch) {
    if (view.rows.isEmpty()) return send("lookup.no_matches")

    val now = System.currentTimeMillis()
    if (!search.flushed) send("lookup.not_flushed")
    send("lookup.headline", "n" to view.stacks)
    val peeks = if (may(Permission.INVENTORY)) PEEKS.filter { it in search.parsed.actions } else emptyList()
    for (row in view.rows) sendMessage(listOf(ChangeLinePresenter.row(row, now), *peeks(row.first, peeks)).joined(" "))
    if (view.total == 1 && search.parsed.turnings) return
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

private fun peeks(line: LoggedLine, peeks: List<String>): Array<Component> {
    val whose = line.whose ?: return emptyArray()
    val millis = if (line.title == "died") line.millis - BEFORE_DEATH_MILLIS else line.millis
    return peeks.map { button("see.button.$it", ClickEvent.runCommand("/tracel peek $it $whose $millis")) }.toTypedArray()
}

private fun footer(view: LookupSearch.View): Component {
    fun does(key: String, flags: String, hover: Component) = tr("lookup.button.$key")
        .clickEvent(ClickEvent.runCommand("/tracel lookup $flags"))
        .hoverEvent(HoverEvent.showText(hover))

    fun turn(key: String, page: Int) = does(key, "p:$page", tr("lookup.hover.page", "page" to page))

    val page = view.page
    val arrows = if (view.total == 1) emptyList() else listOf(
        turn("back", if (page > 1) page - 1 else view.total),
        Component.text("$page/${view.total}", NamedTextColor.WHITE),
        turn("next", if (view.more) page + 1 else 1),
    )
    val export = does("export", "#export", tr("lookup.hover.export"))
    val refresh = does("refresh", "#refresh p:$page", tr("lookup.hover.refresh"))
    return (arrows + export + refresh).joined(" ")
}
