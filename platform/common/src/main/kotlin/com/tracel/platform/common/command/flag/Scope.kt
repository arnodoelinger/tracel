package com.tracel.platform.common.command.flag

import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import com.tracel.platform.common.util.text.tr
import net.kyori.adventure.text.Component
import java.util.*

private val RADIUS = Regex("""(\d+)([bc]?)""")

/**
 * How wide a command may reach.
 */
public object ScopeLimits {
    public const val MAX_BLOCK_RADIUS: Int = 1024
    public const val MAX_CHUNK_RADIUS: Int = MAX_BLOCK_RADIUS shr 4
    public const val DEFAULT_NEAR_RADIUS: Int = 16

    @Volatile
    public var rollbackMaxBlocks: Int? = MAX_BLOCK_RADIUS

    @Volatile
    public var nearRadius: Int = DEFAULT_NEAR_RADIUS
}

/**
 * How far around the player a command looks.
 */
public sealed interface LookupScope {
    public data class Blocks(val radius: Int) : LookupScope {
        override fun toString(): String = "${radius}b"
    }

    public data class Chunks(val radius: Int) : LookupScope {
        override fun toString(): String = "${radius}c"
    }

    public data object CurrentChunk : LookupScope {
        override fun toString(): String = "chunk"
    }

    public data object CurrentBlock : LookupScope {
        override fun toString(): String = "block"
    }
}

/**
 * [this] with what `s:` says: a radius, the whole server, or the name of a world or region.
 */
internal fun ParsedLookupArgs.withScope(value: String): ParsedLookupArgs? {
    val [digits, unit] = RADIUS.matchEntire(value)?.destructured ?: return when (value) {
        "" -> null
        "server" -> copy(everywhere = true)
        "chunk" -> copy(scope = LookupScope.CurrentChunk)
        "block" -> copy(scope = LookupScope.CurrentBlock)
        else -> copy(world = value)
    }
    val radius = digits.toIntOrNull() ?: return copy(world = value)
    return copy(scope = if (unit == "c") LookupScope.Chunks(radius) else LookupScope.Blocks(radius))
}

/**
 * The place [scope] covers around [center]; without a scope the whole [world], or all of them.
 */
internal fun areaOf(center: BlockPlace?, scope: LookupScope?, anyHeight: Boolean, world: UUID?): LookupArea = when {
    scope == null || center == null -> world?.let { LookupArea.World(it) } ?: LookupArea.Server
    scope is LookupScope.Blocks -> LookupArea.Around(center, scope.radius, anyHeight)
    scope is LookupScope.Chunks -> LookupArea.Chunks(center, scope.radius)
    scope == LookupScope.CurrentChunk -> LookupArea.Chunks(center, 0)
    anyHeight -> LookupArea.Around(center, 0, true)
    else -> LookupArea.Cube(center.copy(y = center.y - 1), center)
}

/**
 * Why [scope] cannot be used from [center], or `null` if it can.
 */
internal fun scopeProblem(
    scope: LookupScope,
    center: BlockPlace?,
    world: UUID?,
    worldName: String?,
    maxBlocks: Int,
): Component? {
    val oversized = when (scope) {
        is LookupScope.Blocks -> scope.radius > maxBlocks
        is LookupScope.Chunks -> scope.radius > (maxBlocks shr 4)
        LookupScope.CurrentChunk, LookupScope.CurrentBlock -> false
    }
    return when {
        center == null -> tr("common.reason.needs_player", "scope" to scope)
        world != null && center.world != world -> tr("common.reason.other_world", "scope" to scope, "world" to worldName)
        oversized -> tr("common.reason.too_large", "blocks" to maxBlocks, "chunks" to (maxBlocks shr 4))
        else -> null
    }
}
