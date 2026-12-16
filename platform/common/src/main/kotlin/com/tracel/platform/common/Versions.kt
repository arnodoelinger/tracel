package com.tracel.platform.common

/**
 * Every version `Tracel` keeps.
 *
 * Bumping one means editing this file and, where it says so, adding what the bump needs.
 */
public object Versions {
    /**
     * The layout of what `Tracel` writes.
     *
     * A reader that does not know a version refuses it rather than guess.
     */
    public object Format {
        public const val DB_MAJOR: Int = 1

        public const val DB_MINOR: Int = 1

        public const val RECORD: Byte = 1

        public const val SEGMENT: Int = 3

        public const val MANIFEST: Int = 1

        public const val EXPORT: Int = 1

        public const val CONFIG: Int = 3

        public const val PRESETS: Int = 1
    }

    /**
     * The game.
     */
    public object Minecraft {
        public val SUPPORTED: List<Pair<Int, Int>> = listOf(
            26 to 1,
            26 to 2,
            26 to 3,
            26 to 4,
        )
    }
}
