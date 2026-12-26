package com.tracel.platform.fabric.command

import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.maintenance.setup.SetupAnswers
import com.tracel.platform.common.maintenance.setup.SetupButton
import com.tracel.platform.common.maintenance.setup.SetupInput
import com.tracel.platform.common.maintenance.setup.SetupScreen
import net.kyori.adventure.text.Component
import net.minecraft.core.Holder
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.resources.Identifier
import net.minecraft.server.dialog.ActionButton
import net.minecraft.server.dialog.CommonButtonData
import net.minecraft.server.dialog.CommonDialogData
import net.minecraft.server.dialog.ConfirmationDialog
import net.minecraft.server.dialog.Dialog
import net.minecraft.server.dialog.DialogAction
import net.minecraft.server.dialog.Input
import net.minecraft.server.dialog.NoticeDialog
import net.minecraft.server.dialog.action.CustomAll
import net.minecraft.server.dialog.body.DialogBody
import net.minecraft.server.dialog.body.ItemBody
import net.minecraft.server.dialog.body.PlainMessage
import net.minecraft.server.dialog.input.BooleanInput
import net.minecraft.server.dialog.input.InputControl
import net.minecraft.server.dialog.input.NumberRangeInput
import net.minecraft.server.dialog.input.SingleOptionInput
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStackTemplate
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import net.minecraft.network.chat.Component as GameComponent

private const val BUTTON = "tracel_button"
private const val ICON_SIZE = 16

/**
 * The setup as dialogs of the game.
 */
internal object SetupDialogs {
    val ID: Identifier = Identifier.fromNamespaceAndPath("tracel", "setup")

    // What each player has open. A client may send clicks on what it was never shown
    private val open = ConcurrentHashMap<UUID, List<SetupButton>>()

    fun show(caller: Caller, screen: SetupScreen) {
        val player = (caller as FabricCaller).player ?: return
        open[player.uuid] = screen.buttons
        player.openDialog(Holder.direct(Drawing(player).dialog(screen)))
    }

    /**
     * [player] pressed a button and sent back [answers].
     */
    fun clicked(player: ServerPlayer, answers: Tag?) {
        if (answers !is CompoundTag) return
        val button = open.remove(player.uuid)?.getOrNull(answers.getIntOr(BUTTON, -1)) ?: return
        button.click(Answers(answers))
    }

    private class Answers(private val sent: CompoundTag) : SetupAnswers {
        override fun text(key: String): String? = sent.getString(key).orElse(null)

        override fun flag(key: String): Boolean? = sent.getBoolean(key).orElse(null)

        override fun number(key: String): Float? = sent.getFloat(key).orElse(null)
    }
}

private class Drawing(private val player: ServerPlayer) {
    fun dialog(screen: SetupScreen): Dialog {
        val window = CommonDialogData(
            /* title = */ shown(screen.title),
            /* externalTitle = */ Optional.empty(),
            /* canCloseWithEscape = */ true,
            /* pause = */ true,
            /* afterAction = */ DialogAction.CLOSE,
            /* body = */ screen.body.map { PlainMessage(shown(it), SetupScreen.WIDTH) } + screen.icons.map { icon(it.item, it.text) },
            /* inputs = */ screen.inputs.map { Input(it.key, control(it)) },
        )
        val buttons = screen.buttons.mapIndexed { index, button -> button(index, button.label) }
        return if (buttons.size == 1) NoticeDialog(window, buttons.first()) else ConfirmationDialog(window, buttons[0], buttons[1])
    }

    private fun icon(item: String, text: Component): DialogBody = ItemBody(
        /* item = */ ItemStackTemplate(BuiltInRegistries.ITEM.getValue(Identifier.parse(item))),
        /* description = */ Optional.of(PlainMessage(shown(text), SetupScreen.ICON_TEXT_WIDTH)),
        /* showDecorations = */ true,
        /* showTooltip = */ false,
        /* width = */ ICON_SIZE,
        /* height = */ ICON_SIZE,
    )

    private fun button(index: Int, label: Component) = ActionButton(
        CommonButtonData(shown(label), SetupScreen.BUTTON_WIDTH),
        Optional.of(CustomAll(SetupDialogs.ID, Optional.of(CompoundTag().apply { putInt(BUTTON, index) }))),
    )

    private fun control(input: SetupInput): InputControl = when (input) {
        is SetupInput.Check -> BooleanInput(
            /* label = */ shown(input.label),
            /* initial = */ input.initial,
            /* onTrue = */ "true",
            /* onFalse = */ "false",
        )

        is SetupInput.Slider -> NumberRangeInput(
            /* width = */ SetupScreen.WIDTH,
            /* label = */ shown(input.label),
            /* labelFormat = */ "options.generic_value",
            /* rangeInfo = */ NumberRangeInput.RangeInfo(
                /* start = */ input.range.first.toFloat(),
                /* end = */ input.range.last.toFloat(),
                /* initial = */ Optional.of(input.initial.toFloat()),
                /* step = */ Optional.of(input.range.step.toFloat()),
            ),
        )

        is SetupInput.Choice -> SingleOptionInput(
            /* width = */ SetupScreen.WIDTH,
            /* entries = */ input.options.map { [id, name] ->
                SingleOptionInput.Entry(id, Optional.of(shown(name)), id == input.selected)
            },
            /* label = */ shown(input.label),
            /* labelVisible = */ true,
        )
    }

    private fun shown(text: Component): GameComponent = player.level().server.shown(text, player.locale)
}
