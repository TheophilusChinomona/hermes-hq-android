package net.sitekings.hermeshq.widgets

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import net.sitekings.hermeshq.HermesApp
import net.sitekings.hermeshq.settings.SettingsColors
import net.sitekings.hermeshq.settings.SettingsGroup
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/**
 * [tile-widgets] The widget's settings (iOS: Edit Widget › Tile): pick one of the account's page tiles, grouped by
 * Dashboard page, in the Tiles page's order. Signed out, or no tiles yet, it says so. Choosing writes the choice and
 * draws the widget; a picture not drawn yet comes the next time HQ is on screen.
 */
class TileWidgetConfigActivity : ComponentActivity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        // Backing out leaves no widget behind (the launcher's rule for a configure screen).
        setResult(Activity.RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        enableEdgeToEdge()
        val store = TileWidgetStore(this)
        // HQ's lists may be newer than the store: write it again now (signed in, on screen).
        runCatching { TileWidgetWriter.refresh(this, (application as HermesApp).model) }
        setContent {
            HermesTheme {
                var index by remember { mutableStateOf(store.index()) }
                LaunchedEffect(Unit) { repeat(20) { delay(500); index = store.index() } }
                TileWidgetPicker(index, store.choice(widgetId), onPick = ::pick, onCancel = ::finish)
            }
        }
    }

    private fun pick(key: String?) {
        val store = TileWidgetStore(this)
        store.choose(widgetId, key)
        AppWidgetManager.getInstance(this)?.updateAppWidget(widgetId, TileWidgetProvider.views(this, store, widgetId))
        setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }
}

@Composable
fun TileWidgetPicker(index: TileWidgetIndex?, chosen: String?, onPick: (String?) -> Unit, onCancel: () -> Unit) {
    Column(Modifier.fillMaxSize().background(SettingsColors.page).statusBarsPadding().navigationBarsPadding().testTag("widget.tile.picker")) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.CenterStart)) { Text(TileWidgetCopy.CANCEL, color = HQColors.tint) }
            Text(TileWidgetCopy.NAME, style = HQType.headline, color = HQColors.label, modifier = Modifier.align(Alignment.Center))
        }
        val live = index?.state == TileWidgetIndex.State.LIVE
        when {
            !live -> Quiet(TileWidgetCopy.OPEN, TileWidgetCopy.SIGNED_OUT_LEAD)
            index!!.tiles.isEmpty() -> Quiet(TileWidgetCopy.NO_TILES, TileWidgetCopy.NO_TILES_LINE)
            else -> {
                val current = index.tile(chosen)?.id
                LazyColumn(Modifier.fillMaxSize()) {
                    item {
                        Text(TileWidgetCopy.CHOOSE, style = HQType.largeTitle, color = HQColors.label, modifier = Modifier.padding(start = 20.dp, top = 8.dp))
                        Text(TileWidgetCopy.CHOOSE_LEAD, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp))
                    }
                    index.tiles.groupBy { it.page }.values.forEach { group ->
                        item(key = "page-" + group.first().page) {
                            SettingsGroup(header = group.first().pageName.ifEmpty { "Main" }) {
                                group.forEach { tile ->
                                    Row(
                                        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onPick(tile.id) }.padding(horizontal = 16.dp, vertical = 8.dp)
                                            .testTag("widget.tile.${tile.id}"),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                                            Text(tile.name, style = HQType.body, color = HQColors.label)
                                            Text(tile.bot, style = HQType.footnote, color = HQColors.label2)
                                        }
                                        if (tile.id == current) Icon(Icons.Rounded.Check, null, tint = HQColors.tint, modifier = Modifier.size(20.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Quiet(title: String, line: String) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = HQType.headline.copy(fontWeight = FontWeight.Bold), color = HQColors.label, textAlign = TextAlign.Center)
        Text(line, style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
    }
}
