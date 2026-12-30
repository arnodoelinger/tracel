package com.tracel.api.history

/**
 * Something somebody did that moved neither blocks nor items.
 *
 * @since 1.0.x
 */
public enum class EventKind {
    /**
     * Said something in chat.
     */
    CHAT,

    /**
     * Ran a command.
     */
    COMMAND,

    /**
     * Joined the server.
     */
    JOIN,

    /**
     * Left the server.
     */
    QUIT,

    /**
     * Died.
     */
    DEATH,

    /**
     * Shot or threw a projectile.
     */
    SHOOT,

    /**
     * Hurt a mob or a player.
     */
    HIT,

    /**
     * Clicked a bed.
     */
    CLICK,

    /**
     * Set something up: a beacon, a lodestone compass, an armor stand, an item frame.
     */
    SET,

    /**
     * Pulled something in with a fishing rod.
     */
    PULL,

    /**
     * Pushed a cart.
     */
    PUSH,

    /**
     * Went to bed.
     */
    SLEEP,

    /**
     * Traded with a villager or a wandering trader.
     */
    TRADE,

    /**
     * Teleported.
     */
    TELEPORT,

    /**
     * Something a plugin or an addon wrote down; [EventRecord.name] says what.
     */
    CUSTOM,

    /**
     * Got hurt. What hurts again and again is one record.
     */
    HURT,

    /**
     * Was kicked from the server.
     */
    KICK,

    /**
     * Joined under a new name; the text is the old one.
     */
    RENAME,

    /**
     * Set off a raid.
     */
    RAID,

    /**
     * Tamed an animal.
     */
    TAME,

    /**
     * Named a mob with a name tag.
     */
    NAME,

    /**
     * Got on a mount or into a vehicle.
     */
    MOUNT,

    /**
     * Was at a place, noted now and then. Read only when named.
     */
    POSITION,

    /**
     * Respawned.
     */
    RESPAWN,
}
