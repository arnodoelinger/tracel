package com.tracel.platform.common.startup

import com.tracel.platform.common.util.version.isDevelopmentBuild

/**
 * A development build was started without developer mode.
 */
public class DeveloperModeOff(version: String) : IllegalStateException(
    "Tracel $version is a development build and does not start on its own. Use a release, or set " +
        "developer-mode = true under [startup] in config.toml.",
)

/**
 * Stops a development build that was not asked for.
 */
public fun requireDeveloperMode(version: String, on: Boolean) {
    if (isDevelopmentBuild(version) && !on) throw DeveloperModeOff(version)
}
