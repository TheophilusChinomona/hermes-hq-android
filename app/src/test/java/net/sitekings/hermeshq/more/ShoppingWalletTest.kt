package net.sitekings.hermeshq.more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vectors from upstream `Tests/Settings/ShoppingPaymentsTests.swift` and `Tests/Settings/LinkWalletTests.swift`. */
class ShoppingWalletTest {
    private fun mcp(name: String, enabled: Boolean = true, status: String? = "connected", oauth: Boolean? = null, url: String? = "https://mcp.shop.com/"): String =
        listOfNotNull("\"name\":\"$name\"", "\"transport\":\"http\"", "\"enabled\":$enabled", "\"source\":\"config\"",
            status?.let { "\"status\":\"$it\"" }, "\"auth\":\"oauth\"", oauth?.let { "\"oauth_tokens_present\":$it" }, url?.let { "\"url\":\"$it\"" })
            .joinToString(",", "{", "}")

    private fun servers(vararg rows: String) = json("{\"servers\":[${rows.joinToString(",")}]}")

    private fun items(vararg rows: Triple<String, String, String>) =
        VaultItem.list(json("{\"items\":[" + rows.joinToString(",") { "{\"id\":\"${it.first}\",\"kind\":\"${it.second}\",\"label\":\"${it.third}\"}" } + "]}"))

    @Test fun shopPayStateResolution() {
        assertEquals(ShopPay.NotInstalled, ShopPay.resolve(servers(), null))
        assertEquals(ShopPay.NotInstalled, ShopPay.resolve(servers(mcp("github", url = "https://mcp.github.com/")), null))
        assertEquals(ShopPay.Disabled("shop"), ShopPay.resolve(servers(mcp("shop", enabled = false)), null))
        assertEquals(ShopPay.NeedsSignIn("shop", "https://mcp.shop.com/", optional = true),
            ShopPay.resolve(servers(mcp("shop", status = "connected", oauth = false)), null))
        assertEquals(ShopPay.NeedsSignIn("shop", "https://mcp.shop.com/", optional = false),
            ShopPay.resolve(servers(mcp("shop", status = "failed", oauth = null)), null))
        assertEquals(ShopPay.Connected("shop", "https://mcp.shop.com/"),
            ShopPay.resolve(servers(mcp("shop", status = "connected", oauth = true)), null))
        val failedAuth = ShopPay.resolve(servers(mcp("shop", status = "connected", oauth = true)),
            json("{\"servers\":[{\"name\":\"shop\",\"status\":\"failed\",\"tools\":0}]}"))
        assertTrue(failedAuth is ShopPay.Error)
        assertEquals("shop", (failedAuth as ShopPay.Error).server)
        assertEquals(ShopPay.Connected("my-shop", "https://mcp.shop.com/"),
            ShopPay.resolve(servers(mcp("my-shop", status = "connected", oauth = true)), null))
    }

    @Test fun browserVaultSummaryCountsCardsAndAddressesOnly() {
        assertEquals("None saved", ShoppingVault.summary(emptyList()))
        assertEquals("None saved", ShoppingVault.summary(items(Triple("1", "login", "Site"))))
        assertEquals("1 card", ShoppingVault.summary(items(Triple("1", "payment", "Card"))))
        assertEquals("2 cards, 1 address", ShoppingVault.summary(items(Triple("1", "payment", "Personal"), Triple("2", "payment", "Work"),
            Triple("3", "address", "Home"), Triple("4", "login", "Store"))))
        assertEquals("2 addresses", ShoppingVault.summary(items(Triple("1", "address", "Home"), Triple("2", "address", "Office"))))
    }

    @Test fun linkStatusDecodesCardsAndSummaryLine() {
        val status = LinkWallet.from(json("""
            {"supported": true, "cli_installed": true, "cli_version": "1.7.1", "plugin_enabled": true, "mcp_configured": true,
             "authenticated": true, "can_install": true, "manage_url": "https://app.link.com/settings/payment-methods",
             "cards": [{"id": "pm_1", "brand": "amex", "last4": "1001", "is_default": true},
                       {"id": "pm_2", "brand": "visa", "last4": "4242", "is_default": false}]}
        """))
        assertTrue(status.supported)
        assertTrue(status.authenticated)
        assertEquals(2, status.cards.size)
        assertEquals("Amex ····1001", status.cards.first { it.isDefault }.displayName)
        assertEquals("Amex ····1001 · +1 more", status.summaryLine)
        assertEquals("Visa ····4242", LinkWallet.Card("visa", "4242", true).displayName)
    }
}
