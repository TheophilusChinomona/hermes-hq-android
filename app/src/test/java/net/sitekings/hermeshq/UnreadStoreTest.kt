package net.sitekings.hermeshq

import androidx.test.core.app.ApplicationProvider
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.BotMeta
import net.sitekings.hermeshq.model.SessionPreview
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A bot's dot, once read, stays gone until its chat moves on (owner, 2026-12-12: "Read is not sticking"). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UnreadStoreTest {
    private fun bot(active: Double) = Bot("demo", false, "Demo", null, null, null, false,
        SessionPreview("s1", null, "Bot Chat", "hi", 1.0, active, 3), BotMeta(), null)

    @Test fun readSticksUntilNewActivity() {
        val store = UnreadStore(ApplicationProvider.getApplicationContext())
        val acct = "https://gw.example.com"
        store.update(acct, listOf(bot(1_000.0)), null)                       // first sight: baseline only
        assertEquals(setOf("demo"), store.update(acct, listOf(bot(2_000.0)), null))
        store.markRead(acct, bot(1_000.0), 2_000_000L)                       // read from a stale roster row
        assertEquals(emptySet<String>(), store.update(acct, listOf(bot(2_000.0)), null))
        assertEquals(setOf("demo"), store.update(acct, listOf(bot(3_000.0)), null))
    }
}
