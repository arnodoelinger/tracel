@file:Suppress("UnstableApiUsage")

package com.tracel.platform.paper.features.maintenance

import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.maintenance.setup.SetupAnswers
import com.tracel.platform.common.maintenance.setup.SetupButton
import com.tracel.platform.common.maintenance.setup.SetupInput
import com.tracel.platform.common.maintenance.setup.SetupScreen
import com.tracel.platform.paper.command.player
import io.papermc.paper.dialog.Dialog
import io.papermc.paper.dialog.DialogResponseView
import io.papermc.paper.registry.data.dialog.ActionButton
import io.papermc.paper.registry.data.dialog.DialogBase
import io.papermc.paper.registry.data.dialog.action.DialogAction
import io.papermc.paper.registry.data.dialog.body.DialogBody
import io.papermc.paper.registry.data.dialog.input.DialogInput
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput
import io.papermc.paper.registry.data.dialog.type.DialogType
import net.kyori.adventure.text.event.ClickCallback
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin

/**
 * Shows [screen] to [caller] as a dialog of the game.
 */
internal fun showSetup(plugin: Plugin, caller: Caller, screen: SetupScreen) {
    val player = caller.player ?: return
    val dialog = Dialog.create { factory -> factory.empty().base(screen.base()).type(screen.type()) }
    player.scheduler.run(plugin, { player.showDialog(dialog) }, null)
}

private fun SetupScreen.base(): DialogBase = DialogBase.builder(title)
    .canCloseWithEscape(true)
    .body(
        body.map { DialogBody.plainMessage(it, SetupScreen.WIDTH) } + icons.map { icon ->
            DialogBody.item(ItemStack(checkNotNull(Material.matchMaterial(icon.item))))
                .description(DialogBody.plainMessage(icon.text, SetupScreen.ICON_TEXT_WIDTH))
                .showTooltip(false)
                .build()
        },
    )
    .inputs(inputs.map(::inputOf))
    .build()

private fun SetupScreen.type(): DialogType {
    val drawn = buttons.map(::buttonOf)
    return if (drawn.size == 1) DialogType.notice(drawn.first()) else DialogType.confirmation(drawn[0], drawn[1])
}

private fun buttonOf(button: SetupButton): ActionButton = ActionButton.builder(button.label)
    .width(SetupScreen.BUTTON_WIDTH)
    .action(DialogAction.customClick({ view, _ -> button.click(Answers(view)) }, ClickCallback.Options.builder().build()))
    .build()

private fun inputOf(input: SetupInput): DialogInput = when (input) {
    is SetupInput.Check -> DialogInput.bool(input.key, input.label).initial(input.initial).build()

    is SetupInput.Slider ->
        DialogInput.numberRange(input.key, input.label, input.range.first.toFloat(), input.range.last.toFloat())
            .step(input.range.step.toFloat())
            .initial(input.initial.toFloat())
            .width(SetupScreen.WIDTH)
            .build()

    is SetupInput.Choice -> DialogInput.singleOption(
        input.key,
        input.label,
        input.options.map { [id, name] -> SingleOptionDialogInput.OptionEntry.create(id, name, id == input.selected) },
    ).width(SetupScreen.WIDTH).build()
}

private class Answers(private val view: DialogResponseView) : SetupAnswers {
    override fun text(key: String): String? = view.getText(key)

    override fun flag(key: String): Boolean? = view.getBoolean(key)

    override fun number(key: String): Float? = view.getFloat(key)
}
