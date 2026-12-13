package net.sitekings.hermeshq.settings

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

// Settings › About's What's New and Open-Source Licenses (upstream App/WhatsNew/WhatsNewView.swift, AboutView.swift
// `LicensesView`). What's New reads the app's own CHANGELOG.md, copied into the APK's assets at build time.

/** One version of CHANGELOG.md: its number, date, any lead text, and its groups (Added, Changed, Fixed…) of notes. */
data class ChangelogRelease(val version: String, val date: String?, val intro: List<String>, val groups: List<Pair<String, List<String>>>) {
    val isEmpty: Boolean get() = intro.isEmpty() && groups.all { it.second.isEmpty() }
}

/** CHANGELOG.md in Keep a Changelog's shape, read for What's New. */
object Changelog {
    const val ASSET = "CHANGELOG.md"

    private val heading = Regex("""^##\s+\[?([^\]\s]+)\]?(?:\s*[-–]\s*(.+))?\s*$""")
    private val link = Regex("""\[([^\]]+)]\([^)]*\)""")

    /** Markdown links become their words and code ticks go; the rest stays as written. */
    fun plain(text: String): String = text.replace(link, "$1").replace("`", "").trim()

    /** The releases, newest first as the file has them. An empty Unreleased section is left out. */
    fun parse(markdown: String): List<ChangelogRelease> {
        val releases = ArrayList<ChangelogRelease>()
        var version: String? = null
        var date: String? = null
        var intro = ArrayList<String>()
        var groups = ArrayList<Pair<String, MutableList<String>>>()
        fun close() {
            val v = version ?: return
            val r = ChangelogRelease(v, date, intro.toList(), groups.map { it.first to it.second.toList() })
            if (!r.isEmpty) releases += r
        }
        for (raw in markdown.lines()) {
            val line = raw.trimEnd()
            val h = heading.find(line)
            when {
                line.startsWith("## ") && h != null -> {
                    close()
                    version = h.groupValues[1]
                    date = h.groupValues[2].trim().takeIf { it.isNotEmpty() }
                    intro = ArrayList(); groups = ArrayList()
                }
                version == null -> Unit // the file's own preamble
                line.startsWith("### ") -> groups += line.removePrefix("### ").trim() to ArrayList()
                line.trimStart().startsWith("- ") || line.trimStart().startsWith("* ") -> {
                    val note = plain(line.trimStart().drop(2))
                    if (groups.isEmpty()) groups += "Notes" to ArrayList()
                    groups.last().second += note
                }
                line.isBlank() -> Unit
                // A wrapped note goes on with the one before it; loose text leads the version.
                raw.startsWith(" ") && groups.lastOrNull()?.second?.isNotEmpty() == true -> {
                    val notes = groups.last().second
                    notes[notes.lastIndex] = notes.last() + " " + plain(line)
                }
                else -> intro += plain(line)
            }
        }
        close()
        return releases
    }

    /** The bundled file, or null when the build carried none. */
    suspend fun load(context: Context): List<ChangelogRelease>? = withContext(Dispatchers.IO) {
        runCatching { context.assets.open(ASSET).bufferedReader().use { parse(it.readText()) } }.getOrNull()
    }
}

/** One notice on Open-Source Licenses. */
data class LicenseNotice(val name: String, val meta: String, val text: String)

object LicenseNotices {
    const val INTRO = "This app is built on Hermes Agent by Nous Research and the open-source software below. Tap one to read its license."

    private const val APACHE = "Licensed under the Apache License, Version 2.0 (the \"License\"); you may not use this file except in compliance " +
        "with the License. You may obtain a copy of the License at\n\nhttps://www.apache.org/licenses/LICENSE-2.0\n\nUnless required by " +
        "applicable law or agreed to in writing, software distributed under the License is distributed on an \"AS IS\" BASIS, WITHOUT " +
        "WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the specific language governing permissions " +
        "and limitations under the License."

    private const val MIT = "Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated " +
        "documentation files (the \"Software\"), to deal in the Software without restriction, including without limitation the rights to use, " +
        "copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software " +
        "is furnished to do so, subject to the following conditions:\n\nThe above copyright notice and this permission notice shall be " +
        "included in all copies or substantial portions of the Software.\n\nTHE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, " +
        "EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND " +
        "NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN " +
        "ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE."

    private fun apache(name: String, holder: String) = LicenseNotice(name, "Apache License 2.0", "Copyright $holder\n\n$APACHE")

    /** What the APK ships (app/build.gradle.kts dependencies), A to Z after Hermes Agent. */
    val all: List<LicenseNotice> = listOf(
        LicenseNotice("Hermes Agent", "MIT License", "Copyright Nous Research\n\n$MIT"),
    ) + listOf(
        apache("AndroidX Activity", "The Android Open Source Project"),
        apache("AndroidX Browser", "The Android Open Source Project"),
        apache("AndroidX Lifecycle", "The Android Open Source Project"),
        apache("Jetpack Compose", "The Android Open Source Project"),
        apache("Kotlin", "JetBrains s.r.o. and Kotlin Programming Language contributors"),
        apache("kotlinx.coroutines", "JetBrains s.r.o. and contributors"),
        apache("kotlinx.serialization", "JetBrains s.r.o. and contributors"),
        apache("Material Components for Compose", "The Android Open Source Project"),
        apache("OkHttp", "Square, Inc."),
        apache("Okio", "Square, Inc."),
    ).sortedBy { it.name.lowercase() }
}

/** Settings › About › What's New: the bundled CHANGELOG.md, this version first. */
@Composable
fun WhatsNewPage(currentVersion: String, onBack: () -> Unit) {
    val context = LocalContext.current
    var releases by remember { mutableStateOf<List<ChangelogRelease>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { Changelog.load(context).let { if (it == null) failed = true else releases = it } }
    SettingsPage("What’s New", onBack) {
        val list = releases
        when {
            failed -> item { SectionFooter("The release notes couldn’t load.") }
            list == null -> item { LoadingRow() }
            list.isEmpty() -> item { SectionFooter("No release notes yet.") }
            else -> list.forEach { r ->
                val title = when {
                    r.version.equals("Unreleased", true) -> "Coming Next"
                    r.version == currentVersion -> "Version ${r.version} · This Version"
                    else -> "Version ${r.version}"
                }
                card(key = "v-${r.version}", header = title, footer = r.date) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        r.intro.forEach { Text(it, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(bottom = 8.dp)) }
                        r.groups.forEachIndexed { i, (name, notes) ->
                            Text(name, style = HQType.headline, color = HQColors.label, modifier = Modifier.padding(top = if (i == 0) 0.dp else 12.dp, bottom = 4.dp))
                            notes.forEach { note ->
                                Row(Modifier.padding(vertical = 2.dp)) {
                                    Text("•", style = HQType.body, color = HQColors.label2)
                                    androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
                                    Text(note, style = HQType.body, color = HQColors.label)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Settings › About › Open-Source Licenses: the intro, then one row per notice; a row opens its text. */
@Composable
fun LicensesPage(onBack: () -> Unit) {
    var open by remember { mutableStateOf<LicenseNotice?>(null) }
    open?.let { n ->
        androidx.activity.compose.BackHandler { open = null }
        SettingsPage(n.name, { open = null }) {
            item(key = "text") {
                SelectionContainer {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
                        Text(n.meta, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label)
                        Text(n.text, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(top = 12.dp))
                    }
                }
            }
        }
        return
    }
    SettingsPage("Open-Source Licenses", onBack) {
        item(key = "intro") { SectionFooter(LicenseNotices.INTRO) }
        group("notices") { LicenseNotices.all.forEach { n -> NavRow(n.name, help = n.meta) { open = n } } }
    }
}
