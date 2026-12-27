package com.tracel.platform.common.server

import com.tracel.api.item.GameItem
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.entity.EntityTypeKey
import com.tracel.platform.common.rollback.block.BlockTrait
import java.util.*

/**
 * The game of the running server; one that knows nothing before it starts.
 */
@Volatile
public var game: Game = NoGame

/**
 * What the game knows about players and its own things. One per platform.
 *
 * `null` stands for what it does not know.
 */
public interface Game {
    public fun playerName(player: UUID): String?

    /**
     * The key a client translates into the name of the item or block [id].
     */
    public fun itemTranslation(id: String): String?

    /**
     * The key a client translates into the name of the entity [id].
     */
    public fun entityTranslation(id: String): String?

    /**
     * The key a client translates into the name of the potion effect [id].
     */
    public fun effectTranslation(id: String): String?

    /**
     * [name] as an item, and the blocks it stands as: `redstone` and `minecraft:redstone_wire`.
     */
    public fun material(name: String): Pair<String, Set<String>>?

    /**
     * The item kept as [form].
     */
    public fun item(form: ByteArray): GameItem?

    /**
     * The name someone gave the item kept as [form].
     */
    public fun itemName(form: ByteArray): String?

    /**
     * How history tells [item] from others.
     */
    public fun keyOf(item: GameItem): ItemKey

    /**
     * What a sign kept as [form] says.
     */
    public fun signText(form: ByteArray): String?

    /**
     * What the block state [data] is to a restore.
     */
    public fun blockTraits(data: String): Set<BlockTrait>?

    /**
     * Whether an entity of [type] hangs on a block.
     */
    public fun hangs(type: EntityTypeKey): Boolean

    /**
     * Whether an entity of [type] is alive, so that it dies
     * and is not just taken away.
     */
    public fun lives(type: String): Boolean

    /**
     * Whether [item] gets worn by use.
     */
    public fun wears(item: ItemKey): Boolean
}

private object NoGame : Game {
    override fun playerName(player: UUID): String? = null

    override fun itemTranslation(id: String): String? = null

    override fun entityTranslation(id: String): String? = null

    override fun effectTranslation(id: String): String? = null

    override fun material(name: String): Pair<String, Set<String>>? = null

    override fun item(form: ByteArray): GameItem? = null

    override fun itemName(form: ByteArray): String? = null

    override fun keyOf(item: GameItem): ItemKey = error("There is no game yet.")

    override fun signText(form: ByteArray): String? = null

    override fun blockTraits(data: String): Set<BlockTrait>? = null

    override fun hangs(type: EntityTypeKey): Boolean = false

    override fun lives(type: String): Boolean = false

    override fun wears(item: ItemKey): Boolean = false
}
