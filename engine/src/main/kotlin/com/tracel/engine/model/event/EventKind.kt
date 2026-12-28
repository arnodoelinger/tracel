package com.tracel.engine.model.event

import com.tracel.annotations.Stored

/**
 * What somebody did that changed neither the world nor who holds what.
 */
@Stored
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
