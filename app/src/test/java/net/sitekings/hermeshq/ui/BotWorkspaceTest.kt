package net.sitekings.hermeshq.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class BotWorkspaceTest {
    @Test fun oneGatewayRowUsesFullyRoundedCard() {
        assertEquals(BotCardPosition.ONLY, botCardPosition(0, 1))
    }

    @Test fun multipleRowsKeepContinuousTopMiddleBottomSegmentation() {
        assertEquals(
            listOf(BotCardPosition.FIRST, BotCardPosition.MIDDLE, BotCardPosition.LAST),
            (0..2).map { botCardPosition(it, 3) },
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidPositionIsRejected() {
        botCardPosition(1, 1)
    }
}
