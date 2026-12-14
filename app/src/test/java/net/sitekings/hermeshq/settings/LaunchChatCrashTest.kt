package net.sitekings.hermeshq.settings

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [restore] Reopen Last Chat's "on screen" marker (upstream LaunchChatMemory): a run that ended with a chat in front
 * (a crash, or killed there) never reopens that chat, so a chat that crashes on its data can't crash every launch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LaunchChatCrashTest {
    private val home = "https://home.example.com|qa"
    private val lab = "https://lab.example.com|qa"
    private val line = LaunchChat.line(LaunchChat.Remembered("20261214_093012_a1b2c3", "ivy", "Garden plans", botChat = false))
    private lateinit var prefs: AppPrefs

    @Before fun setUp() {
        prefs = AppPrefs.get(ApplicationProvider.getApplicationContext())
        prefs.setLastChat(home, null); prefs.setLastChat(lab, null); prefs.launchWentToBackground()
    }

    @Test fun aChatLeftOnScreenInFrontIsNotReopened() {
        prefs.setLastChat(home, line, foreground = true)
        // The process ended here, with no trip to the background.
        assertTrue(prefs.takeLaunchCrash(home))
        assertNull(prefs.lastChat(home))
        assertFalse(prefs.takeLaunchCrash(home)) // once only
    }

    @Test fun aCleanTripToTheBackgroundReopensIt() {
        prefs.setLastChat(home, line, foreground = true)
        prefs.launchWentToBackground()
        assertFalse(prefs.takeLaunchCrash(home))
        assertEquals(line, prefs.lastChat(home))
        // Back in front with the chat still on show: the marker is set again.
        prefs.launchCameToFront(home)
        assertTrue(prefs.takeLaunchCrash(home))
    }

    @Test fun aListOnShowSetsNoMarker() {
        prefs.setLastChat(home, line, foreground = true)
        prefs.setLastChat(home, null, foreground = true)
        assertFalse(prefs.takeLaunchCrash(home))
        prefs.launchCameToFront(home)
        assertFalse(prefs.takeLaunchCrash(home))
    }

    @Test fun onlyTheMarkedGatewaysChatIsDropped() {
        prefs.setLastChat(lab, line, foreground = false)
        prefs.setLastChat(home, line, foreground = true)
        assertFalse(prefs.takeLaunchCrash(lab)) // the marker was Home's: Lab's chat still reopens
        assertNull(prefs.lastChat(home))
        assertEquals(line, prefs.lastChat(lab))
    }
}
