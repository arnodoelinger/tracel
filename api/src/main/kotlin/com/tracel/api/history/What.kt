package com.tracel.api.history

import com.tracel.api.TracelDsl
import com.tracel.api.Unstable
import com.tracel.api.actor.Actor
import com.tracel.api.item.ItemKind
import java.util.function.Consumer
import org.bukkit.entity.Player
import java.util.UUID

/**
 * Which records are meant, wherever and whenever they are from. Every field that is set narrows it;
 * left alone it is everything but events.
 *
 * Reading, rolling back and scrubbing all take one, so what was shown can be taken back:
 * ```
 * val grief = what { by(griefer); only(RecordKind.BLOCK) }
 *
 * reads.read(arena, last = 2.hours, grief)
 * rollbacks.borrow(arena) { rollback(last = 2.hours, grief) }
 * ```
 *
 * @since 1.0.x
 */
@Unstable
public data class What(
    public val kinds: Set<RecordKind> = DEFAULT_KINDS,
    public val events: Set<EventKind> = emptySet(),
    public val by: Set<Actor> = emptySet(),
    public val notBy: Set<Actor> = emptySet(),
    public val causes: Set<CauseKind> = emptySet(),
    public val notCauses: Set<CauseKind> = emptySet(),
    public val blockCauses: Set<CauseKind>? = null,
    public val actions: Set<ActionKind> = emptySet(),
    public val item: ItemKind? = null,
    public val exactItem: Boolean = false,
    public val natural: Boolean = true,
    public val entity: UUID? = null,
    public val entityTypes: Set<String> = emptySet(),
    public val notActions: Set<ActionKind> = emptySet(),
    public val notMaterials: Set<String> = emptySet(),
    public val notEntityTypes: Set<String> = emptySet(),
    public val materials: Set<String> = emptySet(),
    public val text: String? = null,
    public val name: String? = null,
) {
    /**
     * The receiver of a `what` block.
     */
    @TracelDsl
    public class Builder(start: What = What()) {
        /**
         * What has been built so far.
         */
        public var what: What = start; private set

        /**
         * Only what one of [actors] did.
         */
        public fun by(vararg actors: Actor) {
            what = what.copy(by = what.by + actors)
        }

        /**
         * Only what [player] did.
         */
        public fun by(player: Player): Unit = by(Actor.Player(player.uniqueId))

        /**
         * Nothing [actors] did.
         */
        public fun notBy(vararg actors: Actor) {
            what = what.copy(notBy = what.notBy + actors)
        }

        /**
         * Only for one of [causes]. Naming a natural one reads it even with [exceptNatural].
         */
        public fun causes(vararg causes: CauseKind) {
            what = what.copy(causes = what.causes + causes)
        }

        /**
         * Nothing for [causes].
         */
        public fun exceptCauses(vararg causes: CauseKind) {
            what = what.copy(notCauses = what.notCauses + causes)
        }

        /**
         * Only block and entity records for one of [causes], where that differs from the [causes] item records and
         * events are held to. Left alone, [causes] covers all.
         */
        public fun blockCauses(vararg causes: CauseKind) {
            what = what.copy(blockCauses = causes.toSet())
        }

        /**
         * Blocks and items of any of [materials].
         */
        public fun materials(vararg materials: String) {
            what = what.copy(materials = what.materials + materials)
        }

        /**
         * Only signs and events that say [text], any case.
         */
        public fun text(text: String) {
            what = what.copy(text = text)
        }

        /**
         * Only entities and items whose custom name contains [name], any case.
         */
        public fun named(name: String) {
            what = what.copy(name = name)
        }

        /**
         * No block or entity record that did one of [actions].
         */
        public fun exceptActions(vararg actions: ActionKind) {
            what = what.copy(notActions = what.notActions + actions)
        }

        /**
         * No blocks or items of [materials].
         */
        public fun exceptMaterials(vararg materials: String) {
            what = what.copy(notMaterials = what.notMaterials + materials)
        }

        /**
         * No entity records of [types].
         */
        public fun exceptEntityTypes(vararg types: String) {
            what = what.copy(notEntityTypes = what.notEntityTypes + types)
        }

        /**
         * Only block and entity records that did one of [actions].
         */
        public fun actions(vararg actions: ActionKind) {
            what = what.copy(actions = what.actions + actions)
        }

        /**
         * Only blocks and items of [material], any variant: `diamond_ore`, `DIAMOND`.
         */
        public fun material(material: String) {
            what = what.copy(item = ItemKind.of(material), exactItem = false)
        }

        /**
         * Only items of exactly [kind], the same name and enchantments included.
         */
        public fun item(kind: ItemKind) {
            what = what.copy(item = kind, exactItem = true)
        }

        /**
         * Without the world's own doings: fire, water, growth.
         */
        public fun exceptNatural() {
            what = what.copy(natural = false)
        }

        /**
         * Only records of [kinds].
         */
        public fun only(vararg kinds: RecordKind) {
            what = what.copy(kinds = kinds.toSet())
        }

        /**
         * Only what happened to or with the entity [uuid], as far as history ties records to one.
         */
        public fun entity(uuid: UUID) {
            what = what.copy(entity = uuid)
        }

        /**
         * Only entity records of [types]: `zombie`, `minecraft:item_frame`.
         *
         * Nothing else has a type to match.
         */
        public fun entityTypes(vararg types: String) {
            what = what.copy(entityTypes = types.toSet())
        }

        /**
         * Events as well, of [kinds] or every kind when none are named.
         */
        public fun events(vararg kinds: EventKind) {
            what = what.copy(kinds = what.kinds + RecordKind.EVENT, events = what.events + kinds)
        }
    }

    /**
     * This, narrowed further by [build].
     */
    public fun with(build: Builder.() -> Unit): What = Builder(this).apply(build).what

    public companion object {
        /**
         * [what], for `Java`.
         */
        @JvmStatic
        public fun of(build: Consumer<Builder>): What = What().with { build.accept(this) }

        @JvmField
        public val DEFAULT_KINDS: Set<RecordKind> = setOf(RecordKind.BLOCK, RecordKind.ENTITY, RecordKind.ITEM)
    }
}

/**
 * A [What] to keep and use more than once.
 *
 * @since 1.0.x
 */
@Unstable
public fun what(build: What.Builder.() -> Unit): What = What().with(build)
