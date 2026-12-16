package net.sitekings.hermeshq.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.R
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/** One choice on the App Icon page (upstream `AppIconChoice`): an activity-alias and its picture. */
data class AppIconChoice(val alias: String, val title: String, val preview: Int)

/**
 * The app's icons (upstream `AppIconChoice.all`, the same 14 in the same order). Android has no alternate icon API: each
 * icon is an `<activity-alias>` with its own launcher entry, and exactly one is enabled. The iOS Look (System, Light,
 * Dark) has no Android match, since a launcher draws the icon it is given.
 */
object AppIcons {
    val all = listOf(
        AppIconChoice("AppIconHalo", "Halo", R.drawable.hq_app_icon),
        AppIconChoice("AppIconHermes", "Hermes", R.drawable.app_icon_hermes),
        AppIconChoice("AppIconFeather", "Feather", R.drawable.app_icon_feather),
        AppIconChoice("AppIconPearl", "Original", R.drawable.app_icon_pearl),
        AppIconChoice("AppIconBlackWhite", "Black & White", R.drawable.app_icon_blackwhite),
        AppIconChoice("AppIconShapes", "Shapes", R.drawable.app_icon_shapes),
        AppIconChoice("AppIconMatrix", "Matrix", R.drawable.app_icon_matrix),
        AppIconChoice("AppIconRobot", "Robot", R.drawable.app_icon_robot),
        AppIconChoice("AppIconFlux", "Flux", R.drawable.app_icon_flux),
        AppIconChoice("AppIconAfterimage", "Afterimage", R.drawable.app_icon_afterimage),
        AppIconChoice("AppIconReplyCut", "Reply Cut", R.drawable.app_icon_replycut),
        AppIconChoice("AppIconTurntaking", "Turntaking", R.drawable.app_icon_turntaking),
        AppIconChoice("AppIconSwoop", "Swoop", R.drawable.app_icon_swoop),
        AppIconChoice("AppIconSilhouette", "Silhouette", R.drawable.app_icon_silhouette),
    )
    val default = all.first()

    private fun component(context: Context, c: AppIconChoice) = ComponentName(context.packageName, "net.sitekings.hermeshq.${c.alias}")

    /** The icon the launcher shows now: the enabled alias (the manifest's default when none was ever changed). */
    fun worn(context: Context): AppIconChoice {
        val pm = context.packageManager
        return all.firstOrNull { c ->
            when (runCatching { pm.getComponentEnabledSetting(component(context, c)) }.getOrNull()) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> c == default && all.none { o ->
                    o != default && runCatching { pm.getComponentEnabledSetting(component(context, o)) }.getOrNull() == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                }
                else -> false
            }
        } ?: default
    }

    /** Wears [choice]: its alias on first, then every other off, so there is never a moment with no launcher entry. */
    fun wear(context: Context, choice: AppIconChoice): Boolean = runCatching {
        val pm = context.packageManager
        pm.setComponentEnabledSetting(component(context, choice), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        all.filter { it != choice }.forEach {
            pm.setComponentEnabledSetting(component(context, it), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
    }.isSuccess
}

/** Settings › Appearance › App Icon (upstream `AppIconPage`): a grid of the icons, the worn one ringed. */
@Composable
fun AppIconPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var worn by remember { mutableStateOf(AppIcons.worn(context)) }
    var failed by remember { mutableStateOf(false) }
    DirectoryPage("App Icon", onBack) {
        group("icons", footer = if (failed) "Couldn’t change the icon. Try again." else "Your Home screen shows the new icon in a moment. Some launchers take a little longer.") {
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                AppIcons.all.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        row.forEach { c ->
                            IconCell(c, c == worn, Modifier.weight(1f)) {
                                if (c != worn) {
                                    failed = !AppIcons.wear(context, c)
                                    if (!failed) worn = c
                                }
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun IconCell(c: AppIconChoice, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.selectable(selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            Image(painterResource(c.preview), null, Modifier.matchParentSize().padding(5.dp).clip(RoundedCornerShape(20.dp)))
            if (selected) Icon(Icons.Rounded.Check, null, tint = SettingsColors.card, modifier = Modifier.align(Alignment.BottomEnd)
                .size(24.dp).background(HQColors.tint, CircleShape).border(2.dp, SettingsColors.card, CircleShape).padding(4.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(c.title, style = HQType.caption1, color = if (selected) HQColors.label else HQColors.label2, maxLines = 2, textAlign = TextAlign.Center)
    }
}
