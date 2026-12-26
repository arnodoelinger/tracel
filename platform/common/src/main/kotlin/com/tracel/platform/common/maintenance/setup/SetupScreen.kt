package com.tracel.platform.common.maintenance.setup

import net.kyori.adventure.text.Component

/**
 * One window of the setup, in the language of who sees it.
 *
 * Each platform draws it with the dialogs the game has.
 */
public class SetupScreen(
    public val title: Component,
    public val body: List<Component>,
    public val icons: List<SetupIcon>,
    public val inputs: List<SetupInput>,
    public val buttons: List<SetupButton>,
) {
    companion {
        public const val WIDTH: Int = 320
        public const val BUTTON_WIDTH: Int = 200
        public const val ICON_TEXT_WIDTH: Int = 280
    }
}

/**
 * [text] beside a picture of [item].
 */
public class SetupIcon(public val item: String, public val text: Component)

/**
 * A button that runs [click] with what was filled in.
 */
public class SetupButton(public val label: Component, public val click: (SetupAnswers) -> Unit)

/**
 * Something to fill in, known by its [key] in the answers.
 */
public sealed interface SetupInput {
    public val key: String
    public val label: Component

    public class Choice(
        override val key: String,
        override val label: Component,
        public val options: List<Pair<String, Component>>,
        public val selected: String,
    ) : SetupInput

    public class Slider(
        override val key: String,
        override val label: Component,
        public val range: IntProgression,
        public val initial: Int,
    ) : SetupInput

    public class Check(
        override val key: String,
        override val label: Component,
        public val initial: Boolean,
    ) : SetupInput
}

/**
 * What a client sent back. `null` is what it left out.
 */
public interface SetupAnswers {
    public fun text(key: String): String?

    public fun flag(key: String): Boolean?

    public fun number(key: String): Float?
}
