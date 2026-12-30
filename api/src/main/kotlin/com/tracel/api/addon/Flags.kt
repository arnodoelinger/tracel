package com.tracel.api.addon

import com.tracel.api.Experimental
import com.tracel.api.history.HistoryQuery
import com.tracel.api.result.Result
import com.tracel.api.world.LookupArea
import java.util.*

/**
 * What a flag is given: the [value] after `name:`, and where the sender stands, so
 * `region:spawn` can mean the spawn of the sender's own world.
 *
 * [world] and [player] are `null` for the console.
 *
 * @property value what was typed after the colon.
 * @property world ID of the world the sender is in.
 * @property player ID of the sender.
 *
 * @since 1.0.x
 */
@Experimental
public data class FlagInput(public val value: String, public val world: UUID?, public val player: UUID?)

/**
 * What a flag narrows a lookup or a rollback by.
 *
 * @since 1.0.x
 */
@Experimental
public fun interface QueryPart {
    /**
     * Narrows what [query] reads. It only builds; nothing is read yet.
     *
     * @param query the query so far.
     */
    public fun narrow(query: HistoryQuery.Builder)

    public companion object {
        /**
         * A part that looks only inside [area].
         *
         * @param area where to look.
         */
        @JvmStatic
        public fun within(area: LookupArea): QueryPart = QueryPart { it.within(area) }
    }
}

/**
 * A `name:value` token an addon adds to [`/tracel lookup`](https://github.com/arnodoelinger/tracel/wiki/%C2%A72.-Features#221-lookup),
 * [`near`](https://github.com/arnodoelinger/tracel/wiki/%C2%A72.-Features#223-near)
 * and [`rollback`](https://github.com/arnodoelinger/tracel/wiki/%C2%A72.-Features#23-rollback):
 * `region:spawn`, `town:Atlantis`.
 *
 * Both calls are made where the command is typed, so keep them quick and never read
 * the world.
 *
 * @since 1.0.x
 */
@Experimental
public interface QueryFlag {
    /**
     * What comes before the colon: lower case letters, digits, `_` and `-`.
     */
    public val name: String

    /**
     * What the tab key shows beside the flag's name.
     */
    public val description: String

    /**
     * Turns [input] into a part of the query, or says in [Result.Error] what is wrong with it;
     * the sender is told so.
     *
     * @param input what was typed, and by whom.
     *
     * @return the part of the query, or what to tell the sender.
     */
    public fun parse(input: FlagInput): Result<QueryPart, String>

    /**
     * What may follow `name:` for [input]`.value` typed so far; whole values,
     * not completions of the typed part.
     *
     * @param input what was typed so far, and by whom.
     *
     * @return values to offer.
     */
    public fun suggest(input: FlagInput): List<String>
}

/**
 * What a [QueryFlag] is built from.
 *
 * @since 1.0.x
 */
@Experimental
public class FlagBuilder internal constructor() {
    private var parser: (FlagInput) -> Result<QueryPart, String> = { Result.Error("this flag takes no value") }
    private var suggester: (FlagInput) -> List<String> = { emptyList() }

    /**
     * What the flag says in the tab list.
     */
    public var description: String = ""

    /**
     * How a value becomes a part of the query.
     *
     * Without it the flag refuses every value.
     *
     * @param parse the same as [QueryFlag.parse].
     */
    public fun parse(parse: (FlagInput) -> Result<QueryPart, String>) {
        parser = parse
    }

    /**
     * What the tab key offers for a value typed so far.
     *
     * Nothing unless set.
     *
     * @param suggest the same as [QueryFlag.suggest].
     */
    public fun suggest(suggest: (FlagInput) -> List<String>) {
        suggester = suggest
    }

    internal fun build(name: String): QueryFlag = object : QueryFlag {
        override val name: String = name
        override val description: String = this@FlagBuilder.description
        override fun parse(input: FlagInput): Result<QueryPart, String> = parser(input)
        override fun suggest(input: FlagInput): List<String> = suggester(input)
    }
}

/**
 * A flag called [name], built by [build]:
 *
 * Example:
 * ```
 * flag("region") {
 *     description = "A WorldGuard region"
 *     parse { input -> regions[input.value]?.let { Result.Ok(QueryPart.within(it.area)) } ?: Result.Error("no such region") }
 *     suggest { input -> regions.names.filter { it.startsWith(input.value) } }
 * }
 * ```
 *
 * @param name what comes before the colon: lower case letters, digits, `_` and `-`.
 * @param build says how it reads a value.
 *
 * @return a flag for [Flags.register].
 *
 * @since 1.0.x
 */
@Experimental
public fun flag(name: String, build: FlagBuilder.() -> Unit): QueryFlag = FlagBuilder().apply(build).build(name)

/**
 * Where flags are registered.
 *
 * @since 1.0.x
 */
@Experimental
public interface Flags {
    /**
     * Registers [flag] until the addon is disabled.
     *
     * @param flag the flag to register.
     *
     * @throws IllegalArgumentException when the name is malformed, taken, or one of `Tracel`'s own.
     */
    public fun register(flag: QueryFlag)
}
