package net.sitekings.hermeshq.demo

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.more.TileAsks
import net.sitekings.hermeshq.more.TileVersion
import net.sitekings.hermeshq.more.TileVersionFiles
import net.sitekings.hermeshq.more.TileVersionList
import net.sitekings.hermeshq.more.Tiles

/**
 * [tiles-v2] The demo's Dashboard: two tiles on the bot's computer (one with versions, one live with a button), the
 * synced pins document, a job that keeps a tile fresh, and bot replies that make and change tiles. Invented data only.
 */
internal object DemoTiles {
    const val FOLDER = "/home/demo/dashboards"
    const val REVENUE = "$FOLDER/revenue.html"
    const val CHECKS = "$FOLDER/site-checks.html"

    private const val STYLE = "<style>:root{color-scheme:light dark}html,body{margin:0;height:100vh;width:100vw;overflow:hidden;" +
        "font:600 4.2vmin -apple-system,Roboto,sans-serif;background:#fff;color:#1c1c1e}" +
        "@media(prefers-color-scheme:dark){html,body{background:#1c1c1e;color:#f2f2f7}}" +
        ".k{font-size:.8em;opacity:.6;text-transform:uppercase;letter-spacing:.04em}.n{font-size:2.6em;font-weight:700}" +
        ".w{padding:6vmin;box-sizing:border-box;height:100%;display:flex;flex-direction:column;gap:2vmin}svg{flex:1;width:100%}" +
        "button{font:inherit;border:0;border-radius:99px;padding:1.6vmin 4vmin;background:#0a84ff;color:#fff}</style>"

    private fun revenue(bars: Boolean, total: String = "$12,480") =
        "<!doctype html><html><head><meta charset=\"utf-8\"><title>Revenue This Week</title>" +
            "<meta name=\"hq-tile-job\" content=\"tile-revenue\">$STYLE</head><body><div class=\"w\">" +
            "<div class=\"k\">Revenue this week · example.com store</div><div class=\"n\">$total</div>" +
            (if (bars) "<svg viewBox=\"0 0 70 30\" preserveAspectRatio=\"none\"><g fill=\"#30d158\">" +
                listOf(12, 18, 15, 22, 26, 19, 28).mapIndexed { i, h -> "<rect x=\"${i * 10 + 1}\" y=\"${30 - h}\" width=\"8\" height=\"$h\" rx=\"1\"/>" }.joinToString("") +
                "</g></svg>"
            else "<svg viewBox=\"0 0 70 30\" preserveAspectRatio=\"none\"><polyline fill=\"none\" stroke=\"#0a84ff\" stroke-width=\"1.5\" " +
                "points=\"0,18 10,12 20,15 30,8 40,4 50,11 60,2 70,6\"/></svg>") +
            "<script type=\"application/json\" id=\"data\">{\"total\": 12480}</script></div></body></html>"

    private fun checks(at: String) =
        "<!doctype html><html><head><meta charset=\"utf-8\"><title>Site Checks</title>" +
            "<meta name=\"hq-tile-refresh\" content=\"300\">$STYLE</head><body><div class=\"w\">" +
            "<div class=\"k\">www.example.com</div><div class=\"n\" style=\"color:#30d158\">All good</div>" +
            "<div>3 pages · under 400 ms · checked $at</div>" +
            "<div><button data-hermes-send=\"Run the site checks again\">Check Now</button></div></div></body></html>"

    fun seed(s: DemoState) {
        s.files[CHECKS] = checks("at 9:00")
        // Revenue was made as a line, then changed to bars: two versions, the bars showing.
        val line = revenue(bars = false)
        val bars = revenue(bars = true)
        val (one, v1) = TileVersionFiles.noting(line, TileVersionList.EMPTY, TileVersion.Kind.MADE, "Revenue this week, with a chart by day", s.startedAt - 3 * 86400)
        val (two, v2) = TileVersionFiles.noting(bars, one, TileVersion.Kind.CHANGED, "Make it a bar chart", s.startedAt - 86400)
        s.files[REVENUE] = bars
        s.files[TileVersionFiles.path(v1!!, REVENUE)] = line
        s.files[TileVersionFiles.path(v2!!, REVENUE)] = bars
        s.files[TileVersionFiles.indexPath(REVENUE)] = two.json().toString()
        s.folders += TileVersionFiles.folder(REVENUE)

        val pins = buildJsonArray {
            add(TilePinsSeed.pin("ledger", REVENUE, "chat-ledger", "Ledger", Tiles.Size.MEDIUM, s.startedAt - 3 * 86400, version = two.current))
            add(TilePinsSeed.pin("scout", CHECKS, DemoState.SCOUT_CHAT, "Website checks", Tiles.Size.SMALL, s.startedAt - 2 * 86400))
        }
        s.bots.getValue("default").uiMeta[Tiles.META_KEY] = buildJsonObject {
            put("v", 1); put("at", (s.startedAt * 1000).toLong()); put("by", "demo")
            put("data", buildJsonObject { put("pins", pins); put("pages", buildJsonArray { add(buildJsonObject { put("id", Tiles.MAIN); put("name", "Main") }) }) })
        }
        // [sync] Settings › Tile Model as the owner's other HQ device set it: the synced settings document brings it here.
        // Only this gateway's own settings, so trying the demo never changes the phone's own appearance or voice choices.
        val at = (s.startedAt * 1000).toLong() - 3_600_000
        val tile = buildJsonObject { put("o", buildJsonObject {
            put("provider", buildJsonObject { put("s", "anthropic") }); put("model", buildJsonObject { put("s", "claude-haiku-4.5") })
        }) }
        s.bots.getValue("default").uiMeta[net.sitekings.hermeshq.sync.GatewaySync.KEY_PREFIX + "settings"] = buildJsonObject {
            put("v", 1); put("at", at); put("by", "iPhone")
            put("data", buildJsonObject { put("hq.tileModels.default|${net.sitekings.hermeshq.sync.SyncedSettings.ACCOUNT_TOKEN}", buildJsonObject { put("at", at); put("v", tile) }) })
        }
    }

    /** The job the revenue tile names. */
    fun job(s: DemoState): JsonObject = buildJsonObject {
        put("id", "tile-revenue"); put("name", "Revenue tile refresh"); put("profile", "ledger")
        put("prompt", "Refresh the Dashboard tile $REVENUE with this week's revenue from the example.com store.")
        put("schedule", buildJsonObject { put("kind", "cron"); put("expr", "0 * * * *"); put("display", "Every hour") })
        put("schedule_display", "Every hour"); put("enabled", true); put("state", "scheduled")
        put("last_run_at", java.time.Instant.ofEpochSecond(s.startedAt.toLong() - 600).toString()); put("last_status", "ok"); put("deliver", "local")
    }

    /** The bot's reply to a tile's ask, after doing it on the demo's computer; null for any other prompt. */
    fun reply(s: DemoState, prompt: String): String? {
        val text = prompt.trim()
        when {
            text.startsWith("Make me a live tile") || text.startsWith("Make me a new live tile") -> {
                val what = Regex("(?:showing|changed to show): (.+)").find(text)?.groupValues?.get(1)?.lineSequence()?.first()?.trim().orEmpty().ifEmpty { "Your tile" }
                val slug = what.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(32).ifEmpty { "tile" }
                var path = "$FOLDER/$slug.html"
                var n = 2
                while (path in s.files) path = "$FOLDER/$slug-${n++}.html"
                s.files[path] = "<!doctype html><html><head><meta charset=\"utf-8\"><title>${what.take(40)}</title>$STYLE</head><body><div class=\"w\">" +
                    "<div class=\"k\">Demo tile</div><div class=\"n\">42</div><div>${escape(what)}</div></div></body></html>"
                return "Done. The tile shows ${what.replaceFirstChar { it.lowercase() }}, with made-up numbers for the demo, and a job keeps it fresh every hour.\n\nMEDIA:$path"
            }
            text.startsWith("Change my Hermes HQ Dashboard tile ") -> {
                val path = TileAsks.pagePath(text.lineSequence().first()) ?: return null
                val what = text.lineSequence().first().substringAfter("$path: ", "").trim()
                val page = s.files[path] ?: return "I couldn't find that tile on this computer."
                s.files[path] = page.replace("</div></body>", "<div class=\"k\">${escape(what)}</div></div></body>")
                return "Changed: ${what.replaceFirstChar { it.lowercase() }}. The job keeps the new look.\n\nMEDIA:$path"
            }
            text.startsWith("I rolled my Hermes HQ tile") -> return "Done. The job keeps this version's look, and the numbers are current."
            text.contains("(Asked from my Hermes HQ tile") -> {
                if (CHECKS in s.files) s.files[CHECKS] = checks("just now")
                return "Checked www.example.com again: all 3 pages answered in under 400 ms."
            }
        }
        return null
    }

    private fun escape(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}

private object TilePinsSeed {
    fun pin(profile: String, value: String, session: String, sessionTitle: String, size: Tiles.Size, at: Double, version: Int? = null) = buildJsonObject {
        put("id", Tiles.key(profile, value)); put("kind", "file"); put("value", value); put("label", value.substringAfterLast('/'))
        put("profile", profile); put("sessionId", session); put("sessionTitle", sessionTitle); put("pinnedAt", at); put("size", size.raw)
        version?.let { put("version", it) }
    }
}

