package com.tracel.platform.paper.startup

import com.tracel.platform.paper.util.version.isDevelopmentBuild

/**
 * A development build was started without developer mode.
 */
class DeveloperFlagMissing(version: String) : IllegalStateException(
    "Tracel $version is a development build. It runs only in developer mode: start the server with " +
        "-D${Developer.PROPERTY}=true, or use a release.",
)

/**
 * Developer mode.
 */
internal object Developer {
    const val PROPERTY: String = "tracel.developer"

    val enabled: Boolean = System.getProperty(PROPERTY)?.let { !it.equals("false", ignoreCase = true) } ?: false

    /**
     * Stops a development build that was not asked for.
     */
    fun require(version: String, on: Boolean = enabled) {
        if (isDevelopmentBuild(version) && !on) throw DeveloperFlagMissing(version)
    }
}
