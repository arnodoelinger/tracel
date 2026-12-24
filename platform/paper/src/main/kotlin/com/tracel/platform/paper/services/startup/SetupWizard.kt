package com.tracel.platform.paper.services.startup

import com.tracel.annotations.Observes
import com.tracel.engine.store.admin.PurgeCategory
import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.command.action.CoreProtectImportAction
import com.tracel.platform.paper.command.action.support.RollbackLimits
import com.tracel.platform.paper.command.permission.Permission
import com.tracel.platform.paper.command.permission.has
import com.tracel.platform.paper.config.AutoPurgeSettings
import com.tracel.platform.paper.config.ConfigEdit
import com.tracel.platform.paper.config.LoggingSettings
import com.tracel.platform.paper.config.ScopeLimits
import com.tracel.platform.paper.integration.coreprotect.source.CoreProtectLocator
import com.tracel.platform.paper.services.maintenance.AutoPurge
import com.tracel.platform.paper.util.runtime.Tried
import com.tracel.platform.paper.util.text.tr
import com.tracel.platform.paper.util.units.MILLIS_PER_DAY
import io.papermc.paper.dialog.Dialog
import io.papermc.paper.dialog.DialogResponseView
import io.papermc.paper.registry.data.dialog.ActionButton
import io.papermc.paper.registry.data.dialog.DialogBase
import io.papermc.paper.registry.data.dialog.action.DialogAction
import io.papermc.paper.registry.data.dialog.body.DialogBody
import io.papermc.paper.registry.data.dialog.input.DialogInput
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput
import io.papermc.paper.registry.data.dialog.type.DialogType
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickCallback
import net.kyori.adventure.translation.GlobalTranslator
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.nio.file.Files
import java.nio.file.Path

private val PURGE_KINDS: List<Triple<String, PurgeCategory, Material>> = listOf(
    Triple("blocks", PurgeCategory.BLOCKS, Material.GRASS_BLOCK),
    Triple("items", PurgeCategory.ITEMS, Material.CHEST),
    Triple("containers", PurgeCategory.CONTAINERS, Material.BARREL),
    Triple("events", PurgeCategory.EVENTS, Material.WRITABLE_BOOK),
)

private const val WIDTH = 320
private const val BUTTON_WIDTH = 200
private const val ICON_WIDTH = 40
private const val PURGE_EVERY_MILLIS = MILLIS_PER_DAY
private const val SHOW_AFTER_TICKS = 20L

/**
 * The welcome setup: a few `Paper` dialogs, one after the other, that ask how long to keep history, how careful
 * rollbacks should be and what to log.
 *
 * Their answers go into `config.toml` once the last question is answered. With `CoreProtect` on the server it
 * offers to bring its history over before saying goodbye.
 */
@Suppress("UnstableApiUsage")
internal class SetupWizard(
    private val plugin: Plugin,
    private val logging: LoggingSettings,
    private val autoPurge: AutoPurge,
    private val limits: RollbackLimits,
    private val coreProtect: CoreProtectImportAction,
    private val state: SetupState,
) {
    /**
     * Starts the setup for [player].
     */
    fun open(player: Player) = show(player, welcome(player, SetupChoices()))

    private fun welcome(player: Player, choices: SetupChoices): Dialog = dialog(
        base(player, "setup.title", body(player, "setup.welcome.hello", "setup.welcome.intro")),
        DialogType.notice(button(player, "setup.button.continue") { _, p -> show(p, purge(p, choices)) }),
    )

    private fun purge(player: Player, choices: SetupChoices): Dialog = dialog(
        base(
            player,
            "setup.purge.title",
            body(player, "setup.purge.explain") +
                    PURGE_KINDS.map { [key, _, icon] -> entry(player, icon, "setup.purge.$key.about") },
            PURGE_KINDS.map { [key, category, _] ->
                choice(
                    player, "keep_$key", "setup.purge.$key.label",
                    SetupChoices.KEEP_CHOICES.map { it.toString() to "setup.purge.option.$it" },
                    choices.keepMonths.getValue(category).toString(),
                )
            },
        ),
        DialogType.notice(button(player, "setup.button.continue") { view, p ->
            for ([key, category, _] in PURGE_KINDS) {
                choices.keepMonths[category] = view.getText("keep_$key")?.toIntOrNull()
                    ?.takeIf { it in SetupChoices.KEEP_CHOICES }
                    ?: SetupChoices.FOREVER
            }
            show(p, entityLimit(p, choices))
        }),
    )

    private fun entityLimit(player: Player, choices: SetupChoices): Dialog = dialog(
        base(
            player,
            "setup.safety.title",
            body(player, "setup.safety.entities.explain"),
            listOf(
                slider(
                    player, "entities", "setup.safety.entities.label",
                    SetupChoices.LIMIT_STEP, SetupChoices.MAX_LIMIT, SetupChoices.LIMIT_STEP,
                    choices.entityLimit ?: SetupChoices.DEFAULT_ENTITY_LIMIT,
                ),
                check(player, "entities_none", "setup.safety.entities.none", choices.entityLimit == null),
            ),
        ),
        DialogType.notice(button(player, "setup.button.continue") { view, p ->
            choices.entityLimit = limit(view, "entities", "entities_none", SetupChoices.DEFAULT_ENTITY_LIMIT)
            show(p, radius(p, choices))
        }),
    )

    private fun radius(player: Player, choices: SetupChoices): Dialog = dialog(
        base(
            player,
            "setup.safety.title",
            body(player, "setup.safety.radius.explain"),
            listOf(
                slider(
                    player, "radius", "setup.safety.radius.label",
                    SetupChoices.LIMIT_STEP, SetupChoices.MAX_LIMIT, SetupChoices.LIMIT_STEP,
                    choices.radius ?: SetupChoices.DEFAULT_RADIUS,
                ),
                check(player, "radius_none", "setup.safety.radius.none", choices.radius == null),
            ),
        ),
        DialogType.notice(button(player, "setup.button.continue") { view, p ->
            choices.radius = limit(view, "radius", "radius_none", SetupChoices.DEFAULT_RADIUS)
            show(p, logging(p, choices))
        }),
    )

    private fun logging(player: Player, choices: SetupChoices): Dialog = dialog(
        base(
            player,
            "setup.logging.title",
            body(player, "setup.logging.explain"),
            listOf(
                check(player, "blocks", "setup.logging.blocks.label", choices.blocks),
                check(player, "items", "setup.logging.items.label", choices.items),
                check(player, "entities", "setup.logging.entities.label", choices.entities),
                check(player, "events", "setup.logging.events.label", choices.events),
                check(player, "damage", "setup.logging.damage.label", choices.entityDamage),
                check(player, "unseen", "setup.logging.unseen.label", choices.unseen),
                check(player, "before", "setup.logging.before.label", choices.predates),
            ),
        ),
        DialogType.notice(button(player, "setup.button.continue") { view, p ->
            choices.blocks = view.getBoolean("blocks") ?: true
            choices.items = view.getBoolean("items") ?: true
            choices.entities = view.getBoolean("entities") ?: true
            choices.events = view.getBoolean("events") ?: true
            choices.entityDamage = view.getBoolean("damage") ?: true
            choices.unseen = view.getBoolean("unseen") ?: true
            choices.predates = view.getBoolean("before") ?: true
            val restart = applyChoices(plugin, limits, autoPurge, logging, choices)
            state.finish()
            if (coreProtectFound()) show(p, migration(p, restart)) else show(p, goodbye(p, restart))
        }),
    )

    private fun migration(player: Player, restart: Boolean): Dialog = dialog(
        base(player, "setup.migrate.title", body(player, "setup.migrate.found", "setup.migrate.explain")),
        DialogType.confirmation(
            button(player, "setup.button.confirm") { _, p ->
                coreProtect.execute(p)
                show(p, goodbye(p, restart))
            },
            button(player, "setup.button.later") { _, p -> show(p, goodbye(p, restart)) },
        ),
    )

    private fun goodbye(player: Player, restart: Boolean): Dialog = dialog(
        base(
            player,
            "setup.title",
            body(
                player,
                *listOfNotNull(
                    "setup.done.config",
                    "setup.done.thanks",
                    "setup.done.restart".takeIf { restart }).toTypedArray()
            ),
        ),
        DialogType.notice(button(player, "setup.button.done") { _, _ -> }),
    )

    private fun coreProtectFound(): Boolean {
        val plugins = plugin.dataFolder.toPath().toAbsolutePath().parent
        return runCatching { CoreProtectLocator.find(plugins) != null }.getOrDefault(false)
    }

    private fun show(player: Player, dialog: Dialog) {
        player.scheduler.run(plugin, { player.showDialog(dialog) }, null)
    }

    private fun dialog(base: DialogBase, type: DialogType): Dialog =
        Dialog.create { factory -> factory.empty().base(base).type(type) }

    private fun base(
        player: Player,
        title: String,
        body: List<DialogBody>,
        inputs: List<DialogInput> = emptyList(),
    ): DialogBase = DialogBase.builder(text(player, title))
        .canCloseWithEscape(true)
        .body(body)
        .inputs(inputs)
        .build()

    private fun body(player: Player, vararg keys: String): List<DialogBody> =
        keys.map { DialogBody.plainMessage(text(player, it), WIDTH) }

    @Suppress("SameParameterValue")
    private fun slider(
        player: Player,
        key: String,
        label: String,
        from: Int,
        to: Int,
        step: Int,
        initial: Int,
    ): DialogInput = DialogInput.numberRange(key, text(player, label), from.toFloat(), to.toFloat())
        .step(step.toFloat())
        .initial(initial.toFloat())
        .width(WIDTH)
        .build()

    private fun choice(
        player: Player,
        key: String,
        label: String,
        entries: List<Pair<String, String>>,
        selected: String,
    ): DialogInput = DialogInput.singleOption(
        key,
        text(player, label),
        entries.map { [id, name] ->
            SingleOptionDialogInput.OptionEntry.create(id, text(player, name), id == selected)
        },
    ).width(WIDTH).build()

    private fun entry(player: Player, icon: Material, key: String): DialogBody =
        DialogBody.item(ItemStack(icon))
            .description(DialogBody.plainMessage(text(player, key), WIDTH - ICON_WIDTH))
            .showTooltip(false)
            .build()

    private fun limit(view: DialogResponseView, slider: String, none: String, otherwise: Int): Int? =
        if (view.getBoolean(none) == true) null
        else view.getFloat(slider)?.toInt()?.coerceIn(SetupChoices.LIMIT_STEP, SetupChoices.MAX_LIMIT) ?: otherwise

    private fun check(player: Player, key: String, label: String, initial: Boolean): DialogInput =
        DialogInput.bool(key, text(player, label)).initial(initial).build()

    private fun button(
        player: Player,
        label: String,
        onClick: (DialogResponseView, Player) -> Unit,
    ): ActionButton = ActionButton.builder(text(player, label))
        .width(BUTTON_WIDTH)
        .action(
            DialogAction.customClick(
                { view, audience -> (audience as? Player)?.let { onClick(view, it) } },
                ClickCallback.Options.builder().build(),
            ),
        )
        .build()

    private fun text(player: Player, key: String): Component = GlobalTranslator.render(tr(key), player.locale())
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

/**
 * Whether the welcome setup still waits to be run. It is a marker file, so a restart does not lose it.
 */
internal class SetupState(dataFolder: Path) {
    val pending: Boolean get() = Files.exists(marker)

    private val marker = dataFolder.resolve(MARKER)

    /**
     * Marks a fresh install as waiting for its setup.
     */
    fun begin() {
        runCatching { Files.createFile(marker) }.orLog(Tried.FILE)
    }

    /**
     * The setup is done.
     */
    fun finish() {
        runCatching { Files.deleteIfExists(marker) }.orLog(Tried.FILE)
    }

    companion {
        private const val MARKER = "setup.pending"
    }
}

/**
 * Shows the welcome setup to an operator who joins while it is still waiting.
 */
internal class SetupListener(
    private val plugin: Plugin,
    private val logging: LoggingSettings,
    private val autoPurge: AutoPurge,
    private val limits: RollbackLimits,
    private val coreProtect: CoreProtectImportAction,
    private val state: SetupState,
) : Listener {
    private val wizard = SetupWizard(
        plugin = plugin,
        logging = logging,
        autoPurge = autoPurge,
        limits = limits,
        coreProtect = coreProtect,
        state = state,
    )

    /**
     * Shows the welcome setup to an operator who joins while it is still waiting.
     */
    @Observes
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        if (!state.pending || !player.has(Permission.DATA)) return
        player.scheduler.runDelayed(plugin, { if (state.pending) wizard.open(player) }, null, SHOW_AFTER_TICKS)
    }
}

/**
 * Writes [choices] into `config.toml` and applies what can change while the server runs: the purge, the
 * entity limit, and the rollback radius.
 *
 * What is logged takes a restart. Says whether it needs one.
 */
internal fun applyChoices(
    plugin: Plugin,
    limits: RollbackLimits,
    autoPurge: AutoPurge,
    logging: LoggingSettings,
    choices: SetupChoices,
): Boolean {
    val file = plugin.dataFolder.toPath().resolve("config.toml")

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
