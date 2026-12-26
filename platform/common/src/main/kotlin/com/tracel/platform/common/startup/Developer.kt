package com.tracel.platform.common.startup

import com.tracel.platform.common.util.version.isDevelopmentBuild

/**
 * A development build was started without developer mode.
 */
public class DeveloperFlagMissing(version: String) : IllegalStateException(
    "Tracel $version is a development build. It runs only in developer mode: start the server with " +
        "-D${Developer.PROPERTY}=true, or use a release.",
)

/**
 * Developer mode.
 */
public object Developer {
    public const val PROPERTY: String = "tracel.developer"

    public val enabled: Boolean = System.getProperty(PROPERTY)?.let { !it.equals("false", ignoreCase = true) } ?: false

    /**
     * Stops a development build that was not asked for.
     */
    public fun require(version: String, on: Boolean = enabled) {
        if (isDevelopmentBuild(version) && !on) throw DeveloperFlagMissing(version)
    }
}
