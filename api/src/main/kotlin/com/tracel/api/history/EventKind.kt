package com.tracel.api.history


/**
 * Something somebody did that moved neither blocks nor items.
 *
 * @since 1.0.x
 */
public enum class EventKind {
    CHAT,
    COMMAND,
    JOIN,
    QUIT,
    DEATH,
    SHOOT,
    HIT,
    CLICK,
    SET,
    PULL,
    PUSH,
    SLEEP,
    TRADE,
    TELEPORT,
    CUSTOM,
    HURT,
    KICK,
    RENAME,
    RAID,
    TAME,
    NAME,
    MOUNT,
    POSITION,
    RESPAWN,
}
