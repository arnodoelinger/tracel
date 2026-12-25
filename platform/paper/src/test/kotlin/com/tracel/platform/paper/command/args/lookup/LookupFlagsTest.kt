package com.tracel.platform.paper.command.args.lookup

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.world.ActionKind
import com.tracel.platform.paper.command.args.action.ActionArgument
import com.tracel.platform.paper.command.args.rollback.RollbackArgument
import com.tracel.platform.paper.command.args.scope.LookupScope
import com.tracel.platform.paper.util.text.Messages
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.kyori.adventure.translation.GlobalTranslator
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.*

private const val NOW = 1_756_000_000_000L

class LookupFlagsTest {
    @Test
    fun `blocks and items are the same two flags under the words people reach for`() {
        assertTrue(parseLookupArgs(listOf("#blocks"), NOW).structureOnly)
        assertFalse(parseLookupArgs(listOf("#blocks"), NOW).materialOnly)
        assertTrue(parseLookupArgs(listOf("#items"), NOW).materialOnly)
        assertFalse(parseLookupArgs(listOf("#items"), NOW).structureOnly)
    }

    @Test
    fun `explosion is a hash flag like blocks and items`() {
        assertEquals(setOf("explosion"), parseLookupArgs(listOf("#explosion"), NOW).actions)
        assertEquals(
            parseLookupArgs(listOf("a:explosion"), NOW).actions,
            parseLookupArgs(listOf("#explosion"), NOW).actions,
        )
    }

    @Test
    fun `s is scope, short`() {
        assertEquals(LookupScope.Blocks(20), parseLookupArgs(listOf("s:20b"), NOW).scope)
        assertEquals(LookupScope.CurrentBlock, parseLookupArgs(listOf("s:block"), NOW).scope)
        assertEquals("world_nether", parseLookupArgs(listOf("s:world_nether"), NOW).world)
        assertEquals(
            0, RollbackArgument.missingBounds(
                parseLookupArgs(listOf("t:10m", "s:2c"), NOW)
            ).size
        )
    }

    @Test
    fun `scope block is the block you stand on, not a world`() {
        (val scope, val world) = parseLookupArgs(listOf("scope:block"), NOW)
        assertEquals(LookupScope.CurrentBlock, scope)
        assertEquals(null, world)
    }

    @Test
    fun `a rollback needs both a time and a scope`() {
        fun missing(vararg flags: String) =
            RollbackArgument.missingBounds(parseLookupArgs(flags.toList(), NOW))

        assertEquals(2, missing().size)
        assertEquals(1, missing("t:10m").size)
        assertEquals(1, missing("scope:20b").size)
        assertEquals(0, missing("t:10m", "scope:world_nether").size)
        assertEquals(0, missing("t:10m", "scope:server").size)
        assertEquals(0, missing("t:10m", "scope:block").size)
        assertEquals(0, missing("time:1h", "scope:2c", "u:Alice").size)
    }

    @Test
    fun `a bare token is an error, every value has its flag`() {
        for (bare in listOf("10m", "20b", "2c", "block", "Steve", "kill", "10")) {
            assertTrue(parseLookupArgs(listOf(bare), NOW).errors.isNotEmpty(), "$bare should not parse on its own")
        }
        (val users, val actions, val since, val scope, val errors) = parseLookupArgs(listOf("t:10m", "s:20b", "u:Steve", "a:kill"), NOW)
        assertEquals(NOW - 600_000, since)
        assertEquals(LookupScope.Blocks(20), scope)
        assertEquals(setOf("Steve"), users)
        assertEquals(setOf("kill"), actions)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `a misspelled flag is an invalid argument`() {
        val hint = parseLookupArgs(listOf("scop:20b"), NOW).errors.single().plain()
        assertTrue("scop:20b" in hint, hint)
    }

    @Test
    fun `a world and a radius are different fields, in either order`() {
        (val scope, val world) = parseLookupArgs(listOf("scope:nether", "scope:20b"), NOW)
        (val scope1 = scope, val world1 = world) = parseLookupArgs(listOf("scope:20b", "scope:nether"), NOW)

        assertEquals(LookupScope.Blocks(20), scope)
        assertEquals("nether", world)
        assertEquals(scope, scope1)
        assertEquals(world, world1)
    }

    @Test
    fun `scope naming a world lands in the world field, not the radius`() {
        (val scope, val world) = parseLookupArgs(listOf("scope:the_end"), NOW)
        assertNull(scope)
        assertEquals("the_end", world)
    }

    @Test
    fun `an oversized radius is still a radius, so the command layer can refuse it`() {
        (val scope, val errors) = parseLookupArgs(listOf("scope:99999b"), NOW)
        assertEquals(LookupScope.Blocks(99999), scope)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `an unparseable flag value is an error, not silence`() {
        assertTrue(parseLookupArgs(listOf("l:many"), NOW).errors.isNotEmpty())
        assertTrue(parseLookupArgs(listOf("no!nsense"), NOW).errors.isNotEmpty())
        assertTrue(parseLookupArgs(listOf("limit:5"), NOW).errors.isNotEmpty())
        assertTrue(parseLookupArgs(listOf("offset:5"), NOW).errors.isNotEmpty())
        assertTrue(parseLookupArgs(listOf("#structure"), NOW).errors.isNotEmpty())
        assertTrue(parseLookupArgs(listOf("#count"), NOW).errors.isNotEmpty())
    }

    @Test
    fun `block and item flags land in the same material field`() {
        assertEquals(setOf("stone"), parseLookupArgs(listOf("b:stone"), NOW).items)
        assertEquals(setOf("stone"), parseLookupArgs(listOf("block:stone"), NOW).items)
        assertEquals(setOf("cookie"), parseLookupArgs(listOf("i:cookie"), NOW).items)
        assertEquals(setOf("cookie"), parseLookupArgs(listOf("item:cookie"), NOW).items)
    }

    @Test
    fun `tab complete offers values after a prefix, not just the prefix itself`() {
        val names = suggestLookupToken(
            "i:st",
            onlinePlayerNames = emptyList(),
            worldNames = emptyList(),
            causeNames = ActionArgument.NAMES,
            itemNames = listOf("stick", "stone", "string"),
            blockNames = listOf("stone", "sand"),
        )
        assertEquals(listOf("i:stick", "i:stone", "i:string"), names)

        val blocks = suggestLookupToken(
            "b:s",
            onlinePlayerNames = emptyList(),
            worldNames = emptyList(),
            causeNames = ActionArgument.NAMES,
            itemNames = listOf("stick"),
            blockNames = listOf("stone", "sand"),
        )
        assertEquals(listOf("b:sand", "b:stone"), blocks)

        val times = suggestLookupToken(
            "t:1",
            onlinePlayerNames = emptyList(),
            worldNames = emptyList(),
            causeNames = ActionArgument.NAMES,
        )
        assertTrue("t:1h" in times)
        assertTrue("t:1d" in times)

        val actions = suggestLookupToken(
            "a:b",
            onlinePlayerNames = emptyList(),
            worldNames = emptyList(),
            causeNames = ActionArgument.NAMES,
        )
        assertTrue("a:block" in actions)
    }
}

class ActionFilterTest {
    @Test
    fun `no action filter selects both halves`() {
        (val structural, val material) = ActionArgument.parse(emptySet())
        assertTrue(structural)
        assertTrue(material)
    }

    @Test
    fun `a block filter leaves the ledger alone`() {
        (val actions, val structural, val material) = ActionArgument.parse(setOf("block"))
        assertTrue(structural)
        assertFalse(material)
        assertEquals(
            setOf(ActionKind.BLOCK_PLACE, ActionKind.BLOCK_BREAK, ActionKind.BLOCK_CHANGE, ActionKind.BLOCK_GROW),
            actions,
        )
    }

    @Test
    fun `a container filter leaves the world alone`() {
        (val causes, val structural, val material) = ActionArgument.parse(setOf("container"))
        assertTrue(material)
        assertFalse(structural)
        assertTrue(CauseKind.PLAYER_ACTION in causes)
    }

    @Test
    fun `an explosion is both a crater and the chests in it`() {
        (val structural, val material) = ActionArgument.parse(setOf("explosion"))
        assertTrue(structural)
        assertTrue(material)
    }

    @Test
    fun `naming one of each keeps both`() {
        (val structural, val material) = ActionArgument.parse(setOf("block", "container"))
        assertTrue(structural)
        assertTrue(material)
    }

    @Test
    fun `an unknown action is reported and changes neither half`() {
        (val unknown, val structural, val material) = ActionArgument.parse(setOf("wat"))
        assertEquals(listOf("wat"), unknown)
        assertTrue(structural)
        assertTrue(material)
    }

    @Test
    fun `a raw cause name narrows both logs`() {
        (val causes, val structural, val material) = ActionArgument.parse(setOf("hopper"))
        assertTrue(CauseKind.HOPPER in causes)
        assertTrue(structural)
        assertTrue(material)
    }
}

private fun Component.plain(locale: Locale = Locale.ENGLISH): String {
    Messages.install(Messages.LOCALES.associateWith {
        val file = Messages::class.java.classLoader.getResourceAsStream("lang/${it.language}.json")
        Messages.read(checkNotNull(file)).mapKeys { key -> Messages.PREFIX + key.key }
    })
    return PlainTextComponentSerializer.plainText().serialize(GlobalTranslator.render(this, locale))
}
