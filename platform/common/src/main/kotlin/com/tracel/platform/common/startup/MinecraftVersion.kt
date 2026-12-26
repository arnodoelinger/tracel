package com.tracel.platform.common.startup

import com.tracel.platform.common.Versions.Minecraft.SUPPORTED
import com.tracel.platform.common.util.version.Version
import java.util.logging.Logger

public val SUPPORTED_VERSIONS: List<MinecraftVersion> = SUPPORTED.map { [major, minor] -> MinecraftVersion(major, minor) }

/**
 * This `Minecraft` is too old, too new, or not to be made out.
 */
public class UnsupportedMinecraft(message: String) : IllegalStateException(message)

/**
 * Minecraft version checker.
 */
public data class MinecraftVersion(val major: Int, val minor: Int) : Comparable<MinecraftVersion> {
    override fun compareTo(other: MinecraftVersion): Int =
        compareBy<MinecraftVersion>({ it.major }, { it.minor }).compare(this, other)

    override fun toString(): String = "$major.$minor"

    companion {
        val oldest: MinecraftVersion get() = SUPPORTED_VERSIONS.min()
        val newest: MinecraftVersion get() = SUPPORTED_VERSIONS.max()

        public fun parse(raw: String): MinecraftVersion? = Version.parse(raw)?.let { MinecraftVersion(it.major, it.minor) }

        /**
         * Whether [raw] is newer than anything `Tracel` was tested on, which it refuses unless
         * [forwardCompatibility] is on. One that is too old it always refuses.
         */
        public fun check(raw: String, forwardCompatibility: Boolean, logger: Logger): Boolean {
            val version = parse(raw) ?: throw UnsupportedMinecraft(
                "Tracel could not read Minecraft version \"$raw\". Oldest supported is $oldest."
            )
            if (version < oldest) throw UnsupportedMinecraft(
                "Tracel does not run on Minecraft $version. Versions below $oldest are not supported."
            )
            if (version in SUPPORTED_VERSIONS) return false
            if (!forwardCompatibility) throw UnsupportedMinecraft(
                "Tracel has not been tested on Minecraft $version, the newest it knows is $newest. Update Tracel, or set " +
                    "forward-compatibility-mode = true under [startup] in config.toml."
            )
            logger.warning("Tracel has not been tested on Minecraft $version. Use with caution!")
            return true
        }
    }
}
