package com.tracel.platform.common.api.addon

import com.tracel.api.access.AccessError
import com.tracel.api.access.Grant
import com.tracel.api.access.TracelConnection
import com.tracel.api.addon.*
import com.tracel.api.result.Result
import com.tracel.api.result.getOrNull
import com.tracel.api.world.NamespacedName
import com.tracel.api.write.WriteError
import kotlinx.coroutines.test.runTest
import net.kyori.adventure.text.Component
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.logging.Logger

class AddonGrantsTest {
    private val logger = Logger.getAnonymousLogger().apply { useParentHandlers = false }

    object Paid : CustomEventType<String> {
        override val name = NamespacedName("eco", "paid")
        override val version = 1
        override fun encode(value: String) = value
        override fun decode(version: Int, text: String) = text
        override fun line(value: String): Component = Component.text(value)
    }

    object Refunds : Reversible<String> {
        override fun undo(step: RollbackStep, value: String) = Unit
        override fun redo(step: RollbackStep, value: String) = Unit
    }

    @Addon(id = "eco")
    class Eco : TracelAddon {
        lateinit var context: AddonContext

        override fun onEnable(context: AddonContext) {
            this.context = context
        }
    }

    private fun enabled(grants: Set<Grant>): Pair<Eco, TracelConnection> {
        val connection = DetachedConnection("Eco", grants)
        val addon = Eco()
        addonManager(logger, Extensions(logger), connection).apply {
            register(addon)
            start()
        }
        return addon to connection
    }

    @Test
    fun `an addon only gets what the admin granted its plugin`() {
        val [eco] = enabled(setOf(Grant.ROLLBACK))
        assertEquals(Result.Error(AccessError.NotGranted(Grant.ATTRIBUTE)), eco.context.recorder)
        assertTrue(eco.context.reversibles is Result.Ok)

        val [bare] = enabled(emptySet())
        assertEquals(Result.Error(AccessError.NotGranted(Grant.ROLLBACK)), bare.context.reversibles)
    }

    @Test
    fun `an event recorded without the attribute grant is refused, not written`() = runTest {
        val [eco] = enabled(setOf(Grant.ROLLBACK))
        val paid = eco.context.reversibles.getOrNull()!!.register(Paid, Refunds)
        assertEquals(Result.Error(WriteError.NotGranted(Grant.ATTRIBUTE)), paid.record("alice bob 100"))
    }

    @Test
    fun `a closed connection cuts the addon off`() {
        val [eco, connection] = enabled(Grant.entries.toSet())
        connection.close()
        assertFalse(connection.isOpen)
        assertEquals(Result.Error(AccessError.Revoked), eco.context.reversibles)
        assertEquals(Result.Error(AccessError.Revoked), eco.context.recorder)
    }
}
