package com.tracel.platform.common.maintenance.setup

import com.tracel.engine.store.admin.PurgeCategory
import com.tracel.platform.common.command.flag.ScopeLimits
import com.tracel.platform.common.command.rollback.RollbackLimits
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.config.AutoPurgeSettings
import com.tracel.platform.common.config.ConfigEdit
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.maintenance.AutoPurge
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.units.MILLIS_PER_DAY
import net.kyori.adventure.text.Component
import net.kyori.adventure.translation.GlobalTranslator
import java.nio.file.Path

private const val PURGE_EVERY_MILLIS = MILLIS_PER_DAY

private val PURGE_KINDS: List<Triple<String, PurgeCategory, String>> = listOf(
    Triple("blocks", PurgeCategory.BLOCKS, "grass_block"),
    Triple("items", PurgeCategory.ITEMS, "chest"),
    Triple("containers", PurgeCategory.CONTAINERS, "barrel"),
    Triple("events", PurgeCategory.EVENTS, "writable_book"),
)

/**
 * The welcome setup: a few screens, one after the other, that ask how long to keep history, how careful
 * rollbacks should be and what to log.
 *
 * Their answers go into `config.toml` once the last question is answered. With the history of another plugin
 * [found] on the server it offers to bring that over before saying goodbye.
 */
public class SetupWizard(
    private val folder: Path,
    private val logging: LoggingSettings,
    private val autoPurge: AutoPurge,
    private val limits: RollbackLimits,
    private val state: SetupState,
    private val show: (Caller, SetupScreen) -> Unit,
    private val found: () -> Boolean = { false },
    private val migrate: (Caller) -> Unit = {},
) {
    public val pending: Boolean get() = state.pending

    /**
     * Starts the setup for [caller].
     */
    public fun open(caller: Caller): Unit = Run(caller).welcome()

    // One player on the way through the screens
    private inner class Run(private val caller: Caller) {
        private val choices = SetupChoices()

        fun welcome() = screen(
            title = "setup.title",
            body = listOf("setup.welcome.hello", "setup.welcome.intro"),
            next { purge() },
        )

        private fun purge() = screen(
            title = "setup.purge.title",
            body = listOf("setup.purge.explain"),
            next { answers ->
                for ([key, category, _] in PURGE_KINDS) {
                    choices.keepMonths[category] = answers.text("keep_$key")?.toIntOrNull()
                        ?.takeIf { it in SetupChoices.KEEP_CHOICES }
                        ?: SetupChoices.FOREVER
                }
                entityLimit()
            },
            icons = PURGE_KINDS.map { [key, _, icon] -> SetupIcon(icon, text("setup.purge.$key.about")) },
            inputs = PURGE_KINDS.map { [key, category, _] ->
                SetupInput.Choice(
                    key = "keep_$key",
                    label = text("setup.purge.$key.label"),
                    options = SetupChoices.KEEP_CHOICES.map { "$it" to text("setup.purge.option.$it") },
                    selected = choices.keepMonths.getValue(category).toString(),
                )
            },
        )

        private fun entityLimit() = screen(
            title = "setup.safety.title",
            body = listOf("setup.safety.entities.explain"),
            next { answers ->
                choices.entityLimit = answers.limit("entities", SetupChoices.DEFAULT_ENTITY_LIMIT)
                radius()
            },
            inputs = limit("entities", choices.entityLimit, SetupChoices.DEFAULT_ENTITY_LIMIT),
        )

        private fun radius() = screen(
            title = "setup.safety.title",
            body = listOf("setup.safety.radius.explain"),
            next { answers ->
                choices.radius = answers.limit("radius", SetupChoices.DEFAULT_RADIUS)
                logging()
            },
            inputs = limit("radius", choices.radius, SetupChoices.DEFAULT_RADIUS),
        )

        private fun logging() = screen(
            title = "setup.logging.title",
            body = listOf("setup.logging.explain"),
            next { answers ->
                choices.blocks = answers.flag("blocks") ?: true
                choices.items = answers.flag("items") ?: true
                choices.entities = answers.flag("entities") ?: true
                choices.events = answers.flag("events") ?: true
                choices.entityDamage = answers.flag("damage") ?: true
                choices.unseen = answers.flag("unseen") ?: true
                choices.predates = answers.flag("before") ?: true
                val restart = apply(choices)
                state.finish()
                if (runCatching(found).getOrDefault(false)) migration(restart) else goodbye(restart)
            },
            inputs = listOf(
                check("blocks", "setup.logging.blocks.label", choices.blocks),
                check("items", "setup.logging.items.label", choices.items),
                check("entities", "setup.logging.entities.label", choices.entities),
                check("events", "setup.logging.events.label", choices.events),
                check("damage", "setup.logging.damage.label", choices.entityDamage),
                check("unseen", "setup.logging.unseen.label", choices.unseen),
                check("before", "setup.logging.before.label", choices.predates),
            ),
        )

        private fun migration(restart: Boolean) = screen(
            title = "setup.migrate.title",
            body = listOf("setup.migrate.found", "setup.migrate.explain"),
            button("setup.button.confirm") {
                migrate(caller)
                goodbye(restart)
            },
            button("setup.button.later") { goodbye(restart) },
        )

        private fun goodbye(restart: Boolean) = screen(
            title = "setup.title",
            body = listOfNotNull(
                "setup.done.config",
                "setup.done.thanks",
                "setup.done.restart".takeIf { restart },
            ),
            button("setup.button.done") {},
        )

        private fun screen(
            title: String,
            body: List<String>,
            vararg buttons: SetupButton,
            icons: List<SetupIcon> = emptyList(),
            inputs: List<SetupInput> = emptyList(),
        ) = show(
            caller,
            SetupScreen(
                title = text(title),
                body = body.map(::text),
                icons = icons,
                inputs = inputs,
                buttons = buttons.asList(),
            ),
        )

        private fun next(click: (SetupAnswers) -> Unit) = button("setup.button.continue", click)

        private fun button(label: String, click: (SetupAnswers) -> Unit) = SetupButton(text(label), click)

        private fun check(key: String, label: String, initial: Boolean) = SetupInput.Check(key, text(label), initial)

        private fun limit(key: String, now: Int?, otherwise: Int) = listOf(
            SetupInput.Slider(
                key = key,
                label = text("setup.safety.$key.label"),
                range = SetupChoices.LIMIT_STEP..SetupChoices.MAX_LIMIT step SetupChoices.LIMIT_STEP,
                initial = now ?: otherwise,
            ),
            check("${key}_none", "setup.safety.$key.none", now == null),
        )

        private fun SetupAnswers.limit(key: String, otherwise: Int): Int? =
            if (flag("${key}_none") == true) null
            else number(key)?.toInt()?.coerceIn(SetupChoices.LIMIT_STEP, SetupChoices.MAX_LIMIT) ?: otherwise

        private fun text(key: String): Component = GlobalTranslator.render(tr(key), caller.locale)
    }

    // The purge, the entity limit and the radius change at once. What is logged takes a restart: says whether it needs one
    private fun apply(choices: SetupChoices): Boolean {
        val file = folder.resolve("config.toml")

        val purging = choices.keepMonths.values.any { it > SetupChoices.FOREVER }
        ConfigEdit.set(file, "purge", "auto-purge", purging.toString())
        ConfigEdit.set(file, "purge", "interval", "\"1d\"")
        val keep = PurgeCategory.entries.associateWith { category ->
            choices.keepMonths.getValue(category).takeIf { it > SetupChoices.FOREVER }?.let { SetupChoices.days(it) }
        }
        for ([category, days] in keep) {
            ConfigEdit.set(file, "purge", "keep-${category.name.lowercase()}", days?.let { "\"${it}d\"" } ?: "\"forever\"")
        }
        ConfigEdit.set(file, "rollback", "entity-restore-limit", choices.entityLimit?.toString() ?: "\"unlimited\"")
        ConfigEdit.set(file, "rollback", "max-radius", choices.radius?.toString() ?: "\"unlimited\"")
        ConfigEdit.set(file, "logging", "blocks", choices.blocks.toString())
        ConfigEdit.set(file, "logging", "items", choices.items.toString())
        ConfigEdit.set(file, "logging", "entities", choices.entities.toString())
        ConfigEdit.set(file, "logging", "events", choices.events.toString())
        ConfigEdit.set(file, "logging", "entity-damage", choices.entityDamage.toString())
        ConfigEdit.set(file, "logging", "unseen", choices.unseen.toString())
        ConfigEdit.set(file, "logging", "before-tracel", choices.predates.toString())

        limits.entities = choices.entityLimit ?: Int.MAX_VALUE
        ScopeLimits.rollbackMaxBlocks = choices.radius

        val purge = AutoPurgeSettings(
            enabled = purging,
            intervalMillis = PURGE_EVERY_MILLIS,
            keep = keep.mapValues { [_, days] -> days?.let { it * PURGE_EVERY_MILLIS } },
        )

        autoPurge.change(purge)

        val wanted = logging.copy(
            blocks = choices.blocks,
            items = choices.items,
            entities = choices.entities,
            events = choices.events,
            entityDamage = choices.entityDamage,
            unseen = choices.unseen,
            predates = choices.predates,
        )
        return wanted != logging
    }
}

/**
 * What the setup collected, one screen at a time.
 */
internal class SetupChoices {
    val keepMonths: MutableMap<PurgeCategory, Int> =
        PurgeCategory.entries.associateWithTo(mutableMapOf()) { FOREVER }

    var entityLimit: Int? = DEFAULT_ENTITY_LIMIT
    var radius: Int? = DEFAULT_RADIUS

    var blocks: Boolean = true
    var items: Boolean = true
    var entities: Boolean = true
    var events: Boolean = true
    var entityDamage: Boolean = true
    var unseen: Boolean = true
    var predates: Boolean = true

    companion {
        const val FOREVER = 0
        const val YEAR_MONTHS = 12
        const val DAYS_PER_MONTH = 30
        const val DAYS_PER_YEAR = 365
        const val DEFAULT_ENTITY_LIMIT = 256
        const val DEFAULT_RADIUS = 256
        const val LIMIT_STEP = 64
        const val MAX_LIMIT = 1024

        val KEEP_CHOICES: List<Int> = listOf(FOREVER, 1, 3, 6, 9, YEAR_MONTHS)

        fun days(months: Int): Int = if (months >= YEAR_MONTHS) DAYS_PER_YEAR else months * DAYS_PER_MONTH
    }
}
