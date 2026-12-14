package com.tracel.platform.paper.bukkit.command

/**
 * Vanilla commands that write blocks without a block event.
 */
internal enum class StructureCommand(val literal: String) {
    SETBLOCK("setblock"),
    FILL("fill"),
    CLONE("clone"),

    ;

    /**
     * Whether someone holding what [holds] says gets this command run for them,
     * [throughExecute] or typed bare.
     *
     * The command is seen before the server has refused anything,
     * so nobody else is going to ask.
     */
    fun runnableBy(holds: (String) -> Boolean, throughExecute: Boolean): Boolean =
        holds(VANILLA_PERMISSION + literal) && (!throughExecute || holds(VANILLA_PERMISSION + "execute"))

    companion {
        private const val VANILLA_PERMISSION = "minecraft.command."

        fun named(name: String?): StructureCommand? = entries.firstOrNull { it.literal == name }
    }
}
