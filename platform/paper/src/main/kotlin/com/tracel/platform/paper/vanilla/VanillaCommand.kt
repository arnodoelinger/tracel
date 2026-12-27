package com.tracel.platform.paper.vanilla

internal const val VANILLA_NAMESPACE: String = "minecraft:"

/**
 * Vanilla commands that change things without saying who did it.
 */
internal enum class VanillaCommand(val literal: String) {
    SETBLOCK("setblock"),
    FILL("fill"),
    CLONE("clone"),
    DATA("data"),
    ITEM("item"),
    LOOT("loot"),
    GIVE("give"),
    CLEAR("clear"),
    SUMMON("summon"),
    KILL("kill"),
    DAMAGE("damage"),
    PLACE("place"),
    KICK("kick"),
    BAN("ban"),
    BAN_IP("ban-ip"),
    WHITELIST("whitelist"),
}
