package com.tracel.platform.paper.command.args.lookup

import com.tracel.platform.paper.util.text.tr

internal const val NOT: String = "!"

internal sealed interface LookupArgument {
    val prefix: String
    infix fun matches(token: String): Boolean
    fun apply(args: ParsedLookupArgs, token: String, nowMillis: Long): ParsedLookupArgs
    fun suggest(ctx: LookupSuggestContext): List<String> = emptyList()

    class Flag(
        override val prefix: String,
        private val set: (ParsedLookupArgs) -> ParsedLookupArgs,
    ) : LookupArgument {
        override infix fun matches(token: String) = token == prefix
        override fun apply(args: ParsedLookupArgs, token: String, nowMillis: Long) = set(args)
    }

    class Multi(
        override val prefix: String,
        private val get: (ParsedLookupArgs) -> Set<String>,
        private val set: (ParsedLookupArgs, Set<String>) -> ParsedLookupArgs,
        private val choices: (LookupSuggestContext) -> List<String> = { emptyList() },
        private val exclude: (ParsedLookupArgs, List<String>) -> ParsedLookupArgs,
    ) : LookupArgument {
        override infix fun matches(token: String) = token.startsWith(prefix)
        override fun apply(args: ParsedLookupArgs, token: String, nowMillis: Long): ParsedLookupArgs {
            val [not, wanted] = names(token.removePrefix(prefix)).partition { it.startsWith(NOT) }
            val excluded = not.map { it.removePrefix(NOT) }.filter(String::isNotBlank)
            return exclude(set(args, get(args) + wanted), excluded)
        }

        override fun suggest(ctx: LookupSuggestContext) = choices(ctx).map { "$prefix$it" }
    }

    class Parsed<T>(
        override val prefix: String,
        private val parse: (String, Long) -> T?,
        private val set: (ParsedLookupArgs, T) -> ParsedLookupArgs,
        private val values: (LookupSuggestContext) -> List<String> = { emptyList() },
    ) : LookupArgument {
        override infix fun matches(token: String) = token.startsWith(prefix)
        override fun apply(args: ParsedLookupArgs, token: String, nowMillis: Long): ParsedLookupArgs {
            val value = parse(token.removePrefix(prefix), nowMillis)
            return if (value == null) {
                args.copy(errors = args.errors + tr("common.invalid", "token" to token))
            } else {
                set(args, value)
            }
        }

        override fun suggest(ctx: LookupSuggestContext) = values(ctx).map { "$prefix$it" }
    }
}

private fun names(value: String): List<String> = value.split(",").filter(String::isNotBlank)
