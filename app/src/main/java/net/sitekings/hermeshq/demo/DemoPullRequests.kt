package net.sitekings.hermeshq.demo

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.sessions.SessionSyncedProjects

/**
 * [coding-pr-review] The demo's coding project: Website is marked a Coding Project (the synced sessions document), and
 * its chats answer `pr-status` with invented pull requests on example/website: one ready to merge, one with a failing
 * check and a second branch, one merged. Mark as Closed is kept in memory. Invented data only.
 */
internal object DemoPullRequests {
    private const val REPO = "example/website"

    /** Website is a Coding Project, as the owner's iPhone would have synced it. */
    fun seed(s: DemoState) {
        s.bots.getValue("default").uiMeta[SessionSyncedProjects.metaKey] = buildJsonObject {
            put("v", 1); put("at", (s.startedAt * 1000).toLong()); put("by", "demo")
            putJsonObject("data") {
                putJsonArray("projectOrder") {}; putJsonArray("favoriteProjects") {}
                putJsonObject("codingProjects") { put(DemoState.WEBSITE, true) }
            }
        }
    }

    private const val HERO_PATCH = "@@ -12,7 +12,7 @@\n <section class=\"hero\">\n   <div class=\"hero-copy\">\n-    <h1>Build faster with Website</h1>\n-    <p>Everything you need to launch.</p>\n+    <h1>Ship your site in a day</h1>\n+    <p>Pages, checks and launch notes, ready when you are.</p>\n     <a class=\"cta\" href=\"/start\">Get started</a>\n   </div>\n </section>"
    private const val CSS_PATCH = "@@ -40,6 +40,9 @@\n .hero h1 {\n-  font-size: 48px;\n+  font-size: clamp(36px, 6vw, 56px);\n+  letter-spacing: -0.02em;\n }\n+.hero p { max-width: 36ch; }"
    private const val NOTES_PATCH = "@@ -1,5 +1,5 @@\n # Release notes 2.4\n-- Changed the export pipeline.\n+- You can export a page as PDF.\n-- Refactored search indexing.\n+- Search finds new pages right away."

    private fun checks(state: String, passed: Int, failed: Int, running: Int, runs: List<Triple<String, String, String?>>, detail: Boolean) = buildJsonObject {
        put("state", state); put("passed", passed); put("failed", failed); put("running", running)
        if (detail) putJsonArray("runs") {
            runs.forEachIndexed { i, (name, st, summary) ->
                addJsonObject {
                    put("name", name); put("state", st)
                    put("url", "https://github.com/$REPO/actions/runs/${7100 + i}")
                    summary?.let { put("summary", it) }
                }
            }
        }
    }

    private fun file(path: String, add: Int, del: Int, patch: String?) = buildJsonObject {
        put("path", path); put("additions", add); put("deletions", del); patch?.let { put("patch", it) }
    }

    private fun size(files: Int, add: Int, del: Int) = buildJsonObject { put("files", files); put("additions", add); put("deletions", del) }

    /** A chat with one pull request: the answer is its entry, and `items` lists it (files and runs ride on the entry). */
    private fun single(closed: Boolean, entry: JsonObject) = buildJsonObject {
        entry.forEach { (k, v) -> if (k != "files") put(k, v) }
        if (closed) put("manual", true)
        putJsonArray("items") { add(entry) }
    }

    /** One chat's answer, or null when it isn't one of Website's. */
    private fun answer(s: DemoState, profile: String, id: String, detail: Boolean): JsonObject? {
        val closed = "$profile/$id" in s.prClosed
        return when (id) {
            DemoState.HERO_CHAT -> {
                val lead = buildJsonObject {
                    put("state", if (closed) "closed" else "open"); put("repo", REPO); put("branch", "hero-refresh"); put("number", 44)
                    put("url", "https://github.com/$REPO/pull/44"); put("source", "github"); put("title", "Refresh the homepage hero"); put("base", "main")
                    put("size", size(3, 9, 4))
                    put("checks", checks("failed", 2, 1, 0, listOf(
                        Triple("Visual diff", "failed", "Hero heading wraps to three lines at 375 px."),
                        Triple("Build", "passed", null), Triple("Links", "passed", null),
                    ), detail))
                    if (detail) putJsonArray("files") {
                        add(file("site/index.html", 2, 2, HERO_PATCH)); add(file("site/styles/hero.css", 4, 1, CSS_PATCH))
                        add(buildJsonObject { put("path", "site/images/hero.webp"); put("additions", 0); put("deletions", 0); put("binary", true) })
                    }
                }
                buildJsonObject {
                    lead.forEach { (k, v) -> if (k != "files") put(k, v) }
                    if (closed) put("manual", true)
                    putJsonArray("items") {
                        add(lead)
                        addJsonObject {
                            put("state", "none"); put("repo", REPO); put("branch", "hero-copy-alt"); put("source", "git"); put("size", size(1, 3, 3))
                            if (detail) putJsonArray("files") { add(file("site/index.html", 3, 3, null)) }
                        }
                    }
                }
            }
            "s-release" -> single(closed, buildJsonObject {
                put("state", if (closed) "closed" else "open"); put("repo", REPO); put("branch", "release-notes-2-4"); put("number", 42)
                put("url", "https://github.com/$REPO/pull/42"); put("source", "github"); put("title", "Friendlier release notes for 2.4"); put("base", "main")
                put("size", size(1, 2, 2))
                put("checks", checks("passed", 3, 0, 0, listOf(Triple("Build", "passed", null), Triple("Links", "passed", null), Triple("Spelling", "passed", null)), detail))
                if (detail) putJsonArray("files") { add(file("docs/release-notes/2.4.md", 2, 2, NOTES_PATCH)) }
            })
            "s-api" -> single(false, buildJsonObject {
                put("state", "merged"); put("repo", REPO); put("branch", "rate-limit-docs"); put("number", 39)
                put("url", "https://github.com/$REPO/pull/39"); put("source", "github"); put("title", "Document API rate limits"); put("base", "main")
                put("size", size(2, 18, 0))
                put("checks", checks("passed", 2, 0, 0, listOf(Triple("Build", "passed", null), Triple("Links", "passed", null)), detail))
                if (detail) putJsonArray("files") { add(file("docs/api/limits.md", 16, 0, null)); add(file("docs/api/index.md", 2, 0, null)) }
            })
            else -> null
        }
    }

    /** `POST …/sessions/pr-status`: Website's chats answered; any other chat left out. */
    fun status(s: DemoState, body: JsonObject): Pair<Int, JsonElement> {
        val detail = (body["detail"] as? JsonPrimitive)?.booleanOrNull == true
        val asked = (body["sessions"] as? JsonArray).orEmpty().mapNotNull { it.asObj() }
        return 200 to buildJsonObject {
            putJsonArray("sessions") {
                asked.forEach { o ->
                    val profile = o.str("profile") ?: return@forEach
                    val id = o.str("id") ?: return@forEach
                    answer(s, profile, id, detail)?.let { a -> add(JsonObject(a + ("profile" to JsonPrimitive(profile)) + ("id" to JsonPrimitive(id)))) }
                }
            }
        }
    }

    /** `PUT …/sessions/pr-mark`: the owner's own Closed label, kept while the demo runs. */
    fun mark(s: DemoState, body: JsonObject): Pair<Int, JsonElement> {
        val profile = body.str("profile") ?: return 400 to buildJsonObject { put("error", "profile is required") }
        val id = body.str("id") ?: return 400 to buildJsonObject { put("error", "id is required") }
        val closed = (body["closed"] as? JsonPrimitive)?.booleanOrNull ?: return 400 to buildJsonObject { put("error", "closed is required") }
        if (closed) s.prClosed += "$profile/$id" else s.prClosed -= "$profile/$id"
        return 200 to buildJsonObject { put("ok", true) }
    }
}
