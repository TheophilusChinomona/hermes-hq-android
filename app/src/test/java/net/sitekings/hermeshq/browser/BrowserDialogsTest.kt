package net.sitekings.hermeshq.browser

import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Address editing, the page's dialogs and choices, and the add-on's update rules (upstream BrowserWireTests, BrowserAddOnUpdateTests). */
class BrowserDialogsTest {
    private fun json(text: String) = HermesJson.parseToJsonElement(text)
    private fun state(dialog: String) = BrowserServerMessage.parse(
        """{"type":"state","tabs":[{"id":"t1","title":"A","url":"https://example.com"}],"tab":"t1","control":{"state":"person","mine":true,"epoch":3},"dialog":$dialog}""",
    ) as BrowserServerMessage.State

    @Test fun typedAddressesBecomeUrlsOrASearch() {
        assertEquals("https://example.com/a?b=1", BrowserAddress.url("  https://example.com/a?b=1 "))
        assertEquals("HTTP://EXAMPLE.COM", BrowserAddress.url("HTTP://EXAMPLE.COM"))
        assertEquals("https://example.com", BrowserAddress.url("example.com"))
        assertEquals("https://shop.example.org:8080/cart", BrowserAddress.url("shop.example.org:8080/cart"))
        assertEquals("https://duckduckgo.com/?q=red%20shoes%20%26%20socks", BrowserAddress.url("red shoes & socks"))
        assertEquals("https://duckduckgo.com/?q=caf%C3%A9", BrowserAddress.url("café"))
        assertNull(BrowserAddress.url("   "))
        assertEquals(2048, BrowserAddress.url("https://example.com/" + "a".repeat(5000))!!.length)
    }

    @Test fun goIsSentWithTheEpoch() {
        assertEquals("""{"type":"go","url":"https://example.com","epoch":4}""", BrowserClientMessage.input(BrowserInput.Go("https://example.com"), 4))
    }

    @Test fun alertConfirmPromptAndLeave() {
        val alert = state("""{"id":7,"kind":"alert","site":"example.com","message":"  Saved.  "}""").state.dialog!!
        assertEquals("example.com says", alert.heading)
        assertEquals("Saved.", alert.body)
        assertEquals(listOf("OK"), alert.choices.map { it.title })
        assertEquals("""{"type":"answer","id":7,"accept":true,"epoch":3}""", BrowserClientMessage.input(alert.answer(alert.choices[0]), 3))

        val confirm = state("""{"id":8,"kind":"confirm","message":"Delete it?"}""").state.dialog!!
        assertEquals("This page says", confirm.heading)
        assertEquals(listOf("Cancel", "OK"), confirm.choices.map { it.title })
        assertEquals("""{"type":"answer","id":8,"accept":false}""", BrowserClientMessage.input(confirm.answer(confirm.choices[0]), null))

        val prompt = state("""{"id":9,"kind":"prompt","message":"Your name?","default":"Ivy"}""").state.dialog!!
        assertEquals("Ivy", prompt.defaultText)
        val ok = prompt.choices.first { it.withText }
        assertEquals("""{"type":"answer","id":9,"accept":true,"text":"Oak"}""", BrowserClientMessage.input(prompt.answer(ok, "Oak"), null))
        // Cancel sends no text.
        assertEquals("""{"type":"answer","id":9,"accept":false}""", BrowserClientMessage.input(prompt.answer(prompt.choices[0], "Oak"), null))

        val leave = state("""{"id":10,"kind":"leave"}""").state.dialog!!
        assertEquals("Leave This Page?", leave.heading)
        assertEquals("Changes you made may not be saved.", leave.body)
        assertEquals(listOf("Stay", "Leave"), leave.choices.map { it.title })
        assertTrue(leave.choices[1].destructive)
        // Only a prompt keeps a default.
        assertNull(state("""{"id":11,"kind":"alert","default":"x"}""").state.dialog!!.defaultText)
    }

    @Test fun accountChoicesAndSignIn() {
        val many = state("""{"id":1,"kind":"accounts","title":"Sign in to example.com","accounts":[{"name":"Ivy Example","email":"ivy@example.com"},{"name":"Oak","email":""},{"name":"","email":""}]}""").state.dialog!!
        assertEquals(2, many.accounts.size)
        assertEquals("Sign in to example.com", many.heading)
        assertEquals(listOf("ivy@example.com", "Oak", "Cancel"), many.choices.map { it.title })
        assertEquals("""{"type":"answer","id":1,"accept":true,"account":1}""", BrowserClientMessage.input(many.answer(many.choices[1]), null))
        assertEquals("example.com is asking which account to sign in with. Take control to answer it.".replace("example.com", "The page"), many.watchingNotice)

        val one = state("""{"id":2,"kind":"accounts","accounts":[{"name":"Ivy Example","email":"ivy@example.com"}]}""").state.dialog!!
        assertEquals("Sign In", one.heading)
        assertEquals("Continue as Ivy Example", one.choices[0].title)

        assertNull(state("""{"id":3,"kind":"accounts","accounts":[]}""").state.dialog)
        val signin = state("""{"id":4,"kind":"signin","site":"example.com"}""").state.dialog!!
        assertEquals(listOf("Cancel", "Continue"), signin.choices.map { it.title })
        assertEquals("example.com is asking which account to sign in with. Take control to answer it.", signin.watchingNotice)
        val failed = state("""{"id":5,"kind":"signin_error","message":"Try later."}""").state.dialog!!
        assertEquals("Couldn’t Sign In", failed.heading)
        assertEquals("example.com is showing a message. Take control to answer it.", state("""{"id":6,"kind":"alert","site":"example.com"}""").state.dialog!!.watchingNotice)
    }

    @Test fun badDialogsAreIgnored() {
        assertNull(state("""{"kind":"alert"}""").state.dialog)
        assertNull(state("""{"id":"x","kind":"alert"}""").state.dialog)
        assertNull(state("""{"id":1.5,"kind":"alert"}""").state.dialog)
        assertNull(state("""{"id":1,"kind":"popup"}""").state.dialog)
        assertNull(state("null").state.dialog)
        assertEquals(2000, state("""{"id":1,"kind":"alert","message":"${"m".repeat(3000)}"}""").state.dialog!!.message.length)
    }

    @Test fun theAddOnsUpdateRules() {
        val old = json("""{"installed":true,"protocol":3,"version":"3.6.0","features":{"control":true}}""")
        assertEquals(BrowserAddOn.Need.OUTDATED, BrowserAddOn.need(old))
        assertEquals("3.6.0", BrowserHealth.popupsUpdate(old, null))
        assertNull(BrowserHealth.popupsUpdate(old, "3.6.0"))
        val current = json("""{"installed":true,"protocol":3,"version":"3.13.1","features":{"control":true,"dialogs":true}}""")
        assertNull(BrowserAddOn.need(current))
        assertTrue(BrowserHealth.relaysPopups(current))
        assertNull(BrowserHealth.popupsUpdate(current, null))
        assertTrue(BrowserAddOn.isOn(current))
        assertFalse(BrowserAddOn.isOn(old))
        assertNull(BrowserAddOn.need(json("""{"installed":true,"protocol":2,"version":"1.0"}""")))

        val drifted = json("""{"installed":false,"protocol":3,"version":"3.7.0","drift":["browser tools unavailable (ImportError)","hooks moved."]}""")
        assertEquals(BrowserSetup.DRIFT, BrowserHealth.setup(drifted))
        assertEquals(BrowserAddOn.Need.OFF, BrowserAddOn.need(drifted))
        assertEquals("browser tools unavailable; hooks moved", BrowserHealth.driftWords(drifted))
        val off = BrowserAddOn.offCopy(drifted)
        assertEquals(BrowserEmptyCopy.Action.UPDATE, off.action)
        assertTrue(off.body, off.body.contains("Add‑on ${BrowserAddOn.WANTED_VERSION} fixes this"))
        // Current and off all the same: reinstalling can't help, so no button.
        val currentOff = json("""{"installed":false,"protocol":3,"version":"3.13.1","drift":["x"]}""")
        assertNull(BrowserAddOn.offCopy(currentOff).action)
        assertFalse(BrowserAddOn.isOn(currentOff))
    }

    @Test fun theRequestForTheMainBotNamesTheSourceAndVersion() {
        assertTrue(BrowserAddOn.request(false).contains("hermes plugins install ${BrowserAddOn.SOURCE} --enable"))
        assertTrue(BrowserAddOn.request(true).contains("version ${BrowserAddOn.WANTED_VERSION} or newer"))
        assertNotNull(BrowserAddOnSetup.words(BrowserAddOnSetup.Phase.Refused(true, BrowserAddOnSetup.REFUSED)).second)
    }
}
