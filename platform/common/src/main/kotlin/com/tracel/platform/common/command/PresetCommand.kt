package com.tracel.platform.common.command

import com.tracel.platform.common.command.flag.FlagProfile
import com.tracel.platform.common.command.flag.lists
import com.tracel.platform.common.command.flag.parseLookupArgs
import com.tracel.platform.common.command.flag.suggestFlags
import com.tracel.platform.common.command.preset.Preset
import com.tracel.platform.common.command.preset.PresetStore
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.GameServer
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.common.command.tree.Suggestion
import com.tracel.platform.common.command.tree.Takes
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.command.tree.starting
import com.tracel.platform.common.util.text.asReason
import com.tracel.platform.common.util.text.badFlags
import com.tracel.platform.common.util.text.button
import com.tracel.platform.common.util.text.card
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.info
import com.tracel.platform.common.util.text.joined
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.text.tryHint
import com.tracel.platform.common.util.text.usage
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent

private val STARTERS = listOf("grief", "creeper", "tnt", "lava", "raid")

private const val MAX_PERSONAL = 50

/**
 * `/tracel preset`: flags kept under a name, for one player or for the whole server.
 *
 * [nothing] is what to try when there is nothing to be done.
 */
public class PresetCommand(
    private val store: PresetStore,
    private val server: GameServer,
    private val nothing: () -> Component,
) {
    public val branch: Branch = command("preset", Permission.PRESET) {
        run { it.caller.usage("preset") }
        word("list", "preset_list") { run { list(it.caller) } }
        word("add", "preset_add") {
            run { it.caller.usage("preset add") }
            argument("name", Takes.WORD, ::newNames) {
                argument("flags", Takes.THE_REST, { caller, typed -> suggestFlags(FlagProfile.PRESET, typed, server.lists(caller)) }) {
                    run { save(it.caller, it.text("name"), it.words("flags")) }
                }
            }
        }
        named("show", { true }, ::show)
        named("share", { it.owner != null }, ::share)
        named("unshare", { it.owner == null }, ::unshare)
        named("delete", { true }, ::delete)
    }

    private fun Branch.named(word: String, offered: (Preset) -> Boolean, work: (Caller, String) -> Unit) {
        word(word, "preset_$word") {
            run { it.caller.usage("preset $word") }
            argument("name", Takes.WORD, { caller, typed ->
                store.visibleTo(caller.uuid).filter(offered).map { Suggestion(it.name, Component.text(it.text)) }.starting(typed)
            }) {
                run { work(it.caller, it.text("name").lowercase()) }
            }
        }
    }

    private fun newNames(caller: Caller, typed: String): List<Suggestion> {
        val mine = store.visibleTo(caller.uuid).map { Suggestion(it.name, tr("suggest.preset_replace", "flags" to it.text)) }
        val fresh = STARTERS.map { Suggestion(it, tr("suggest.preset_name")) }
        return (mine + fresh).distinctBy { it.text }.starting(typed)
    }

    private fun list(caller: Caller) {
        val entries = store.visibleTo(caller.uuid).map { (name, owner, text) ->
            tr(if (owner == null) "preset.list.entry_server" else "preset.list.entry", "name" to name, "flags" to text)
                .clickEvent(ClickEvent.suggestCommand("/tracel rollback @$name "))
                .hoverEvent(HoverEvent.showText(tr("preset.list.hover", "name" to name)))
        }
        if (entries.isNotEmpty()) return caller.card("preset.list.title", *entries.toTypedArray())
        caller.card("preset.list.title", info(tr("preset.list.empty.info")), tryHint(tr("preset.list.empty.hint")))
    }

    private fun show(caller: Caller, name: String) {
        val preset = store.find(name, caller.uuid) ?: return missing(caller, name)
        caller.card(
            tr("preset.show", "name" to preset.name),
            tr("preset.label.flags", "flags" to preset.text),
            tr("preset.label.for", "who" to who(preset.owner == null)),
            Component.empty(),
            buttons(caller, preset),
        )
    }

    private fun save(caller: Caller, typed: String, tokens: List<String>) {
        val name = typed.lowercase()
        val owner = caller.uuid
        val parsed = parseLookupArgs(
            tokens = tokens.filterNot { it.startsWith("@") },
            nowMillis = System.currentTimeMillis(),
            addons = server.flags,
            caller = caller,
        )
        val mine = store.visibleTo(owner).filter { it.owner == owner }
        val full = owner != null && mine.size >= MAX_PERSONAL && mine.none { it.name == name }
        when {
            !PresetStore.validName(name) -> refuse(caller, tr("preset.reason.bad_name", "name" to typed), "name")
            tokens.isEmpty() -> refuse(caller, tr("preset.reason.add_empty"), "add")
            tokens.any { it.startsWith("@") } -> refuse(caller, tr("preset.reason.add_nested"), "nested")
            parsed.errors.isNotEmpty() -> caller.badFlags("preset.failed", parsed.errors.asReason(), "lookup")
            parsed.confirmed -> refuse(caller, tr("preset.reason.add_confirm"), "confirm")
            full -> refuse(caller, tr("preset.reason.too_many", "limit" to MAX_PERSONAL), "delete")
            else -> {
                val saved = Preset(name, owner, tokens.joinToString(" "))
                store.save(saved)
                caller.card(
                    "preset.saved",
                    tr("preset.label.name", "name" to name),
                    tr("preset.label.flags", "flags" to saved.text),
                    tr("preset.label.for", "who" to who(owner == null)),
                    Component.empty(),
                    buttons(caller, saved),
                )
            }
        }
    }

    private fun share(caller: Caller, name: String) {
        val owner = caller.uuid
        val mine = owner != null && store.find(name, owner)?.owner == owner
        when {
            !caller.may(Permission.PRESET_GLOBAL) -> refuse(caller, tr("preset.reason.global_perm"), "admin")
            !mine && store.find(name, null) != null -> already(caller, name, server = true)
            !mine -> missing(caller, name)
            !store.move(name, owner, null) -> refuse(caller, tr("preset.reason.taken", "name" to name), "rename")
            else -> done(caller, "shared", name, server = true)
        }
    }

    private fun unshare(caller: Caller, name: String) {
        val owner = caller.uuid
        when {
            !caller.may(Permission.PRESET_GLOBAL) -> refuse(caller, tr("preset.reason.global_perm"), "admin")
            owner == null -> refuse(caller, tr("preset.reason.console"), "delete")
            store.find(name, null) == null ->
                if (store.find(name, owner) == null) missing(caller, name) else already(caller, name, server = false)

            !store.move(name, null, owner) -> refuse(caller, tr("preset.reason.taken", "name" to name), "delete")
            else -> done(caller, "unshared", name, server = false)
        }
    }

    private fun delete(caller: Caller, name: String) {
        when {
            caller.uuid != null && store.delete(name, caller.uuid) -> done(caller, "deleted", name, server = false)
            store.find(name, null) == null -> missing(caller, name)
            !caller.may(Permission.PRESET_GLOBAL) -> refuse(caller, tr("preset.reason.global_perm"), "admin")
            store.delete(name, null) -> done(caller, "deleted", name, server = true)
        }
    }

    private fun done(caller: Caller, what: String, name: String, server: Boolean) = caller.card(
        "preset.$what",
        tr("preset.label.name", "name" to name),
        tr("preset.label.for", "who" to who(server)),
    )

    private fun missing(caller: Caller, name: String) =
        refuse(caller, tr("preset.reason.missing", "name" to name), "list")

    private fun already(caller: Caller, name: String, server: Boolean) =
        caller.failed("preset.failed", tr("preset.reason.already", "name" to name, "who" to who(server)), nothing())

    private fun refuse(caller: Caller, reason: Component, hint: String) =
        caller.failed("preset.failed", reason, tr("preset.hint.$hint"))

    private fun buttons(caller: Caller, preset: Preset): Component {
        val name = preset.name
        val shared = preset.owner == null
        val global = caller.may(Permission.PRESET_GLOBAL)
        fun run(word: String) = button("preset.button.$word", ClickEvent.runCommand("/tracel preset $word $name"), "name" to name)
        val buttons = listOfNotNull(
            button("preset.button.use", ClickEvent.suggestCommand("/tracel rollback @$name "), "name" to name),
            if (caller.uuid != null && global) run(if (shared) "unshare" else "share") else null,
            if (!shared || global) run("delete") else null,
        )
        return buttons.joined(" ")
    }

    private fun who(server: Boolean): Component = tr(if (server) "preset.for.server" else "preset.for.you")
}
