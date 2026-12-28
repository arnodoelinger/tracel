package com.tracel.platform.common.util.version

import java.util.*

private val LOOSE = Regex(
    """v?($NUMBER)(?:\.($NUMBER))?(?:\.($NUMBER))?""" +
        """(?:-((?:$IDENTIFIER)(?:\.(?:$IDENTIFIER))*))?""" +
        """(?:\+([0-9a-zA-Z-]+(?:\.[0-9a-zA-Z-]+)*))?""",
)

private const val NUMBER = """0|[1-9]\d*"""
private const val IDENTIFIER = """$NUMBER|\d*[a-zA-Z-][0-9a-zA-Z-]*"""

/**
 * A release version.
 */
public class Version private constructor(
    public val major: Int,
    public val minor: Int,
    public val patch: Int,
    public val preRelease: String?,
    public val build: String?,
) : Comparable<Version> {
    private val identifiers: List<String> = preRelease?.split('.').orEmpty()

    public val isPreRelease: Boolean get() = preRelease != null

    override fun compareTo(other: Version): Int = when {
        major != other.major -> major.compareTo(other.major)
        minor != other.minor -> minor.compareTo(other.minor)
        patch != other.patch -> patch.compareTo(other.patch)
        isPreRelease != other.isPreRelease -> if (isPreRelease) -1 else 1
        else -> comparePreRelease(other)
    }

    override fun equals(other: Any?): Boolean = other is Version && compareTo(other) == 0

    override fun hashCode(): Int = Objects.hash(major, minor, patch, preRelease)

    override fun toString(): String = buildString {
        append(major).append('.').append(minor).append('.').append(patch)
        preRelease?.let { append('-').append(it) }
        build?.let { append('+').append(it) }
    }

    private fun comparePreRelease(other: Version): Int {
        for (i in 0 until minOf(identifiers.size, other.identifiers.size)) {
            val order = compareIdentifiers(identifiers[i], other.identifiers[i])
            if (order != 0) return order
        }
        return identifiers.size.compareTo(other.identifiers.size)
    }

    companion {
        public fun parse(text: String): Version? {
            val groups = LOOSE.matchEntire(text)?.groupValues ?: return null
            return Version(
                major = groups[1].toIntOrNull() ?: return null,
                minor = groups[2].ifEmpty { "0" }.toIntOrNull() ?: return null,
                patch = groups[3].ifEmpty { "0" }.toIntOrNull() ?: return null,
                preRelease = groups[4].ifEmpty { null },
                build = groups[5].ifEmpty { null },
            )
        }
    }
}

/**
 * A build made from the source tree, ahead of every release it is named after: there is nothing to update to.
 */
public fun Version.isDevelopment(): Boolean = preRelease?.startsWith("dev", ignoreCase = true) == true

/**
 * Whether [version], as `plugin.yml` names it, is a development build.
 */
public fun isDevelopmentBuild(version: String): Boolean = Version.parse(version)?.isDevelopment() == true

/**
 * [version] in the pretty format: `1.0.0 Release`, `1.0.0 Preview 4`, `1.0.0 Developer`.
 */
public fun prettyVersion(version: String): String {
    val parsed = Version.parse(version) ?: return version
    val number = "${parsed.major}.${parsed.minor}.${parsed.patch}"
    val stage = parsed.preRelease ?: return "$number Release"
    if (parsed.isDevelopment()) return "$number Developer"
    return "$number ${stage.replace('.', ' ').replaceFirstChar(Char::uppercase)}"
}

private fun compareIdentifiers(a: String, b: String): Int {
    val aNumber = a.all { it in '0'..'9' }
    val bNumber = b.all { it in '0'..'9' }
    return when {
        aNumber && bNumber -> if (a.length != b.length) a.length.compareTo(b.length) else a.compareTo(b)
        aNumber -> -1
        bNumber -> 1
        else -> a.compareTo(b)
    }
}
