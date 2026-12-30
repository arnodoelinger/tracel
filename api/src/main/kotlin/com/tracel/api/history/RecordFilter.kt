package com.tracel.api.history

import com.tracel.api.TracelDsl
import com.tracel.api.actor.Actor
import com.tracel.api.item.ItemKind
import java.util.*
import java.util.function.Consumer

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
 * An empty set or `null` does not narrow anything.
 *
 * @property kinds the kinds of record, all but events by default.
 * @property events the kinds of event; empty is every one but [EventKind.POSITION].
 * @property by only what one of these did.
 * @property notBy nothing any of these did.
 * @property causes only for one of these causes.
 * @property notCauses nothing for any of these causes.
 * @property blockCauses the causes block and entity records are held to instead of [causes]; `null`
 * for the same.
 * @property actions only block and entity records that did one of these.
 * @property item only blocks and items of this kind.
 * @property exactItem whether the variant of [item] has to match too.
 * @property natural whether the world's own doings are read.
 * @property entity only what happened to or with the entity of this ID.
 * @property entityTypes only entity records of these types.
 * @property notActions no block or entity record that did one of these.
 * @property notMaterials no blocks or items of these materials.
 * @property notEntityTypes no entity records of these types.
 * @property materials only blocks and items of these materials.
 * @property text only signs and events that say this, in any case.
 * @property name only entities and items whose custom name contains this, in any case.
 *
 * @since 1.0.x
 */
public data class RecordFilter(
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
     *
     * @param start what to begin with.
     */
    @TracelDsl
    public class Builder(start: RecordFilter = RecordFilter()) {
        /**
         * What has been built so far.
         */
        public var what: RecordFilter = start; private set

        /**
         * Only what one of [actors] did.
         *
         * Called again, it adds to the ones before. [Actor.Natural] cannot be mixed with others.
         *
         * @param actors who may have done it.
         */
        public fun by(vararg actors: Actor) {
            what = what.copy(by = what.by + actors)
        }

        /**
         * Only what [player] did.
         *
         * @param player ID of the player.
         */
        public fun by(player: UUID): Unit = by(Actor.Player(player))

        /**
         * Nothing [actors] did.
         *
         * @param actors whose doings to leave out.
         */
        public fun notBy(vararg actors: Actor) {
            what = what.copy(notBy = what.notBy + actors)
        }

        /**
         * Only for one of [causes]. Naming a natural one reads it even with [exceptNatural].
         *
         * @param causes the causes to keep.
         */
        public fun causes(vararg causes: CauseKind) {
            what = what.copy(causes = what.causes + causes)
        }

        /**
         * Nothing for [causes].
         *
         * @param causes the causes to leave out.
         */
        public fun exceptCauses(vararg causes: CauseKind) {
            what = what.copy(notCauses = what.notCauses + causes)
        }

        /**
         * Only block and entity records for one of [causes], where that differs from the [causes]
         * item records and events are held to. Left alone, [causes] covers all.
         *
         * @param causes the causes to keep; they replace the ones before.
         */
        public fun blockCauses(vararg causes: CauseKind) {
            what = what.copy(blockCauses = causes.toSet())
        }

        /**
         * Blocks and items of [materials].
         *
         * @param materials material names, e.g., `diamond_ore`, `DIAMOND`.
         */
        public fun materials(vararg materials: String) {
            what = what.copy(materials = what.materials + materials)
        }

        /**
         * Only signs and events that say [text], any case.
         *
         * @param text the part of the text to look for.
         */
        public fun text(text: String) {
            what = what.copy(text = text)
        }

        /**
         * Only entities and items whose custom name contains [name], any case.
         *
         * @param name the part of the name to look for.
         */
        public fun named(name: String) {
            what = what.copy(name = name)
        }

        /**
         * No block or entity record that did one of [actions].
         *
         * @param actions the actions to leave out.
         */
        public fun exceptActions(vararg actions: ActionKind) {
            what = what.copy(notActions = what.notActions + actions)
        }

        /**
         * No blocks or items of [materials].
         *
         * @param materials material names, e.g., `diamond_ore`, `DIAMOND`.
         */
        public fun exceptMaterials(vararg materials: String) {
            what = what.copy(notMaterials = what.notMaterials + materials)
        }

        /**
         * No entity records of [types].
         *
         * @param types entity types, e.g., `zombie`, `minecraft:item_frame`.
         */
        public fun exceptEntityTypes(vararg types: String) {
            what = what.copy(notEntityTypes = what.notEntityTypes + types)
        }

        /**
         * Only block and entity records that did one of [actions].
         *
         * @param actions the actions to keep.
         */
        public fun actions(vararg actions: ActionKind) {
            what = what.copy(actions = what.actions + actions)
        }

        /**
         * Only blocks and items of [material], any variant, e.g., `diamond_ore`, `DIAMOND`.
         *
         * @param material the material name; it replaces the one before.
         */
        public fun material(material: String) {
            what = what.copy(item = ItemKind.of(material), exactItem = false)
        }

        /**
         * Only items of exactly [kind], the same name and enchantments included.
         *
         * @param kind the item, as [HistoryReads.kindOf] names it.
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
         *
         * @param kinds the kinds to keep; they replace the ones before.
         */
        public fun only(vararg kinds: RecordKind) {
            what = what.copy(kinds = kinds.toSet())
        }

        /**
         * Only what happened to or with the entity [uuid], as far as history ties records to one.
         *
         * @param uuid ID of the entity.
         */
        public fun entity(uuid: UUID) {
            what = what.copy(entity = uuid)
        }

        /**
         * Only entity records of [types], e.g., `zombie`, `minecraft:item_frame`.
         *
         * Nothing else has a type to match.
         *
         * @param types the types to keep; they replace the ones before.
         */
        public fun entityTypes(vararg types: String) {
            what = what.copy(entityTypes = types.toSet())
        }

        /**
         * Events as well, of [kinds] or every kind but [EventKind.POSITION] when none are named.
         *
         * @param kinds the kinds of event to add.
         */
        public fun events(vararg kinds: EventKind) {
            what = what.copy(kinds = what.kinds + RecordKind.EVENT, events = what.events + kinds)
        }
    }

    /**
     * This, narrowed further by [build].
     *
     * @param build what to change.
     *
     * @return a new one; this one stays as it is.
     */
    public fun with(build: Builder.() -> Unit): RecordFilter = Builder(this).apply(build).what

    public companion object {
        /**
         * [what], for `Java`.
         *
         * @param build names the records.
         */
        @JvmStatic
        public fun of(build: Consumer<Builder>): RecordFilter = RecordFilter().with { build.accept(this) }

        /**
         * What is read unless told otherwise: everything but events.
         */
        @JvmField
        public val DEFAULT_KINDS: Set<RecordKind> = setOf(RecordKind.BLOCK, RecordKind.ENTITY, RecordKind.ITEM)
    }
}

/**
 * A [RecordFilter] to keep and use more than once.
 *
 * @param build names the records.
 *
 * @since 1.0.x
 */
public fun what(build: RecordFilter.Builder.() -> Unit): RecordFilter = RecordFilter().with(build)
