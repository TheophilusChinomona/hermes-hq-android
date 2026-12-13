package net.sitekings.hermeshq.more

import net.sitekings.hermeshq.net.GatewayError
import org.junit.Assert.assertEquals
import org.junit.Test

/** Vectors from upstream `Tests/Pages/More/NotAvailableWordsTests.swift`, through `MoreWire.reason`. */
class MoreWireTest {
    private fun http(status: Int, body: String?) = GatewayError("http-$status", "Gateway HTTP $status", status, body)

    @Test fun unknownRouteReadsAsNotAvailable() {
        assertEquals(MoreWire.olderHermes, MoreWire.reason(http(404, """{"detail":"Not Found"}""")))
        assertEquals(MoreWire.olderHermes, MoreWire.reason(http(405, """{"detail":"Method Not Allowed"}""")))
        assertEquals(MoreWire.olderHermes, MoreWire.reason(http(404, null)))
        assertEquals(MoreWire.olderHermes, MoreWire.reason(http(404, "<html>404</html>")))
        assertEquals("Not available on this Hermes. Updating Hermes may add it.", MoreWire.olderHermes)
    }

    @Test fun otherStatusesKeepTheirWords() {
        assertEquals("Not Found", MoreWire.reason(http(500, """{"detail":"Not Found"}""")))
        assertEquals("The gateway couldn’t do that.", MoreWire.reason(http(500, null)))
    }

    @Test fun notAvailableBodyNamesThePage() {
        assertEquals("This Hermes doesn’t have Messaging. Updating Hermes may add it.", MoreWire.notAvailableBody("Messaging"))
        assertEquals("Not Available on This Hermes", MoreWire.notAvailableTitle)
    }
}
