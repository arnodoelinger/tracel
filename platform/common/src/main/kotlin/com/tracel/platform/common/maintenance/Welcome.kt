package com.tracel.platform.common.maintenance

import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.common.maintenance.setup.SetupWizard
import com.tracel.platform.common.util.text.joined
import com.tracel.platform.common.util.text.newlines
import com.tracel.platform.common.util.text.say
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.version.isDevelopmentBuild
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent

private const val NOTICE_AFTER_TICKS = 40L
private const val SETUP_AFTER_TICKS = 20L

/**
 * What an operator who joins gets to see: that this is a development build,
 * that a newer `Tracel` is out, and the setup while it still waits.
 */
public class Welcome(
    private val version: String,
    private val updates: UpdateChecker?,
    private val setup: SetupWizard,
    private val later: (Caller, Long, () -> Unit) -> Unit,
) {
    private val development = isDevelopmentBuild(version)

    /**
     * [caller] has just joined.
     */
    public fun joined(caller: Caller) {
        if (caller.may(Permission.STATUS)) {
            if (development) later(caller, NOTICE_AFTER_TICKS) { caller.say(developmentBuild()) }
            if (updates?.available != null) later(caller, NOTICE_AFTER_TICKS) {
                updates.available?.let { caller.say(update(it)) }
            }
        }
        if (setup.pending && caller.may(Permission.DATA)) later(caller, SETUP_AFTER_TICKS) {
            if (setup.pending) setup.open(caller)
        }
    }

    private fun developmentBuild(): Component = newlines(
        tr("update.dev_title", "version" to version),
        Component.empty(),
        tr("update.ran", "version" to version),
        tr("update.dev_advice"),
    )

    private fun update(release: Release): Component = newlines(
        tr("update.title", "version" to release.version),
        Component.empty(),
        tr("update.ran", "version" to version),
        tr("update.advice"),
        Component.empty(),
        listOf(
            tr("update.download")
                .hoverEvent(HoverEvent.showText(tr("update.download_hover")))
                .clickEvent(ClickEvent.openUrl(release.download)),
            tr("update.news")
                .hoverEvent(HoverEvent.showText(tr("update.news_hover")))
                .clickEvent(ClickEvent.openUrl(release.page)),
        ).joined("  "),
    )
}
