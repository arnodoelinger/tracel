package com.tracel.platform.paper.features.addon

import com.tracel.api.addon.*
import com.tracel.api.result.Res
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import com.tracel.platform.common.command.flag.FlagProfile
import com.tracel.platform.common.command.flag.SuggestLists
import com.tracel.platform.common.command.flag.builtInFlags
import com.tracel.platform.common.command.flag.missingBounds
import com.tracel.platform.common.command.flag.parseLookupArgs
import com.tracel.platform.common.command.flag.query
import com.tracel.platform.common.command.flag.suggestFlags
import com.tracel.platform.common.command.tree.Suggestion
import com.tracel.platform.paper.command.PaperServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.*
import java.util.logging.Logger

class AddonFlagsTest {
    private val logger = Logger.getAnonymousLogger().apply { useParentHandlers = false }
    private val manager = AddonManager(logger, isPluginEnabled = { true }, extensions = Extensions.live)
    private val world = UUID(0, 7)
    private val spawn = LookupArea.Around(BlockPlace(world, 0, 64, 0), 32)
    private val now = 1_000_000L

    @Addon(id = "regions")
    class Regions(private val area: LookupArea) : TracelAddon {
        lateinit var context: AddonContext

        override fun onEnable(context: AddonContext) {
            this.context = context
            context.flags.register(
                flag("region") {
                    description = "A region"
                    parse { input ->
                        if (input.value == "spawn") Res.Ok(QueryPart.within(area)) else Res.Err("no region of that name")
                    }
                    suggest { listOf("spawn", "arena", "market") }
                },
            )
        }
    }

    @BeforeEach
    fun reserve() {
        Extensions.live.reservedFlags = builtInFlags()
    }

    @AfterEach
    fun stop() {
        manager.stop()
        Extensions.live.reservedFlags = emptySet()
    }

    private fun read(flags: List<String>) = parseLookupArgs(flags, now, PaperServer.flags)

    private fun start(): Regions = Regions(spawn).also {
        manager.register(it)
        manager.start()
    }

    @Test
    fun `a flag an addon added turns into a part of the query`() {
        start()

        val parsed = read(listOf("region:spawn", "t:10m"))

        assertTrue(parsed.errors.isEmpty())
        val query = parsed.query()
        assertEquals(spawn, query.area)
    }

    @Test
    fun `an area flag stands in for scope when a rollback needs one`() {
        start()

        assertTrue(missingBounds(read(listOf("t:10m", "region:spawn"))).isEmpty())
        assertEquals(1, missingBounds(read(listOf("t:10m"))).size)
    }

    @Test
    fun `a value the flag refuses is an error, and nothing narrows`() {
        start()

        (val errors, val parts) = read(listOf("region:nowhere"))

        assertEquals(1, errors.size)
        assertTrue(parts.isEmpty())
    }

    @Test
    fun `without the addon the token is not a flag`() {
        assertEquals(1, read(listOf("region:spawn")).errors.size)

        start()
        manager.stop()

        assertEquals(1, read(listOf("region:spawn")).errors.size)
    }

    @Test
    fun `tab offers the flag, then what may follow it`() {
        start()
        val lists = SuggestLists(addons = PaperServer.flags)

        val names = suggestFlags(FlagProfile.LOOKUP, "reg", lists)
        val values = suggestFlags(FlagProfile.LOOKUP, "region:a", lists)

        assertEquals(listOf("region:"), names.map(Suggestion::text))
        assertEquals(setOf("region:arena", "region:market", "region:spawn"), values.map(Suggestion::text).toSet())
    }

    @Test
    fun `a name that is Tracel's own, malformed or taken cannot be registered`() {
        val addon = start()

        for (bad in listOf("t", "scope", "Region", "two words", "")) {
            assertThrows(IllegalArgumentException::class.java, { addon.context.flags.register(flag(bad) {}) }, bad)
        }
        assertThrows(IllegalArgumentException::class.java) { addon.context.flags.register(flag("region") {}) }
    }
}
