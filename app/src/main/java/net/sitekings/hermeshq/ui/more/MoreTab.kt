package net.sitekings.hermeshq.ui.more
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog

import net.sitekings.hermeshq.settings.bots.CapabilitiesScreen
import net.sitekings.hermeshq.settings.bots.CapabilityTab
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSwitch
import net.sitekings.hermeshq.ui.kit.HQType

/** Pages that are ui/more's own: AppHost hands these route names here. */
object MoreRoutes {
    val own = setOf("favorites", "gateway", "import-sessions", "command-center", "command-center.logs", "usage", "spawn-tree", "star-map", "passwords", "shopping",
        "tasks", "files", "review", "terminal", "pinned", "marketplace", "capabilities", "connectors", "composio", "messaging", "webhooks")
    fun isOwn(route: String?) = route != null && (route in own || route.startsWith("plugin-page."))
}

/**
 * The More tab: the hub, or one of its pages on top ([page] is the route; [open] pushes another, null goes back to the
 * hub). Settings, Kanban, Artifacts and Bot Profiles are other owners' pages: AppHost routes those names.
 */
@Composable
fun MoreTab(model: AppModel, toolRows: List<String>, page: String?, open: (String?) -> Unit, openChat: (String, String, String) -> Unit) {
    val back = { open(null) }
    when {
        page == null -> MoreHub(model, toolRows) { open(it) }
        page == "favorites" -> FavoritesScreen(model, onBack = back, open = { open(it) }, openChat = openChat)
        page == "gateway" -> GatewayPage(model, back)
        page == "import-sessions" -> ImportSessionsScreen(model, back, openChat)
        page == "command-center" -> StatusScreen(model, back) { open(it) }
        page == "command-center.logs" -> RecentLogsScreen(model) { open("command-center") }
        page == "usage" -> UsageScreen(model, back)
        page == "spawn-tree" -> SpawnTreeScreen(model, back, openChat)
        page == "star-map" -> StarMapScreen(model, back)
        page == "passwords" -> PasswordsScreen(model, back)
        page == "shopping" -> ShoppingScreen(model, back)
        page == "tasks" -> TasksScreen(model, back, openChat)
        page == "files" -> FilesScreen(model, back)
        page == "review" -> ChangesScreen(model, back)
        page == "terminal" -> TerminalScreen(model, back)
        page == "pinned" -> TilesScreen(model, back, openChat)
        page == "marketplace" -> MarketplaceScreen(model, back)
        page == "capabilities" -> CapabilitiesScreen(model, "default", CapabilityTab.SKILLS, back)
        page == "connectors" -> CapabilitiesScreen(model, "default", CapabilityTab.CONNECTORS, back)
        page == "composio" -> ComposioScreen(model, back)
        page == "messaging" -> MessagingScreen(model, back)
        page == "webhooks" -> WebhooksScreen(model, back)
        page.startsWith("plugin-page.") -> PluginPageScreen(model, page.removePrefix("plugin-page."), back)
        else -> MorePage(page, back) { PageState("Not in This Build", "This page isn’t part of HQ for Android yet.") }
    }
}

/** Public entry points for other owners' routes ("passwords", "shopping" from Settings). */
@Composable fun PasswordsRoute(model: AppModel, onBack: () -> Unit) = PasswordsScreen(model, onBack)
@Composable fun ShoppingRoute(model: AppModel, onBack: () -> Unit) = ShoppingScreen(model, onBack)

/** The gateway card's page: this gateway, switching and adding gateways, notifications, sign out. */
@Composable
fun GatewayPage(model: AppModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val accounts by model.accounts.collectAsState()
    val phase by model.phase.collectAsState()
    val current = (phase as? AppModel.Phase.SignedIn)?.account
    var confirmSignOut by remember { mutableStateOf(false) }
    val keep by model.alertPrefs.keepConnected.collectAsState()
    val previews by model.alertPrefs.previews.collectAsState()
    MorePage("Gateway", onBack) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            item {
                MoreGroup(header = "Gateways") {
                    accounts.forEachIndexed { i, a ->
                        if (i > 0) RowDivider(16)
                        val isCurrent = a.key == current?.key
                        Row(Modifier.fillMaxWidth().clickable(enabled = !isCurrent) { model.switchTo(a) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(a.displayHost, style = if (isCurrent) HQType.headline else HQType.body, color = HQColors.label)
                                Text(a.displayUser + if (!a.signedIn) " · signed out" else "", style = HQType.footnote, color = HQColors.label2)
                            }
                            if (isCurrent) Icon(Icons.Rounded.Check, "Current", tint = HQColors.tint)
                        }
                    }
                    RowDivider(16)
                    ActionRow("Add Gateway") { model.addGateway() }
                }
            }
            item {
                MoreGroup(header = "Notifications", footer = "Stay connected keeps HQ connected in the background so replies and approvals can alert you. It uses some battery. Secrets are always masked.") {
                    Row(Modifier.fillMaxWidth().clickable { model.setKeepConnected(!keep) }.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Stay Connected", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f)); HQSwitch(keep) { model.setKeepConnected(it) }
                    }
                    RowDivider(16)
                    Row(Modifier.fillMaxWidth().clickable { model.alertPrefs.setPreviews(!previews) }.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Show Previews", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f)); HQSwitch(previews) { model.alertPrefs.setPreviews(it) }
                    }
                }
            }
            if (current != null) item {
                MoreGroup { ActionRow("Sign Out of ${current.displayHost}", color = LocalChatColors.current.danger) { confirmSignOut = true } }
                Text("HQ for Android · ${net.sitekings.hermeshq.BuildConfig.VERSION_NAME}", style = HQType.footnote, color = HQColors.label2,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
    if (confirmSignOut) HQAlertDialog(
        onDismissRequest = { confirmSignOut = false },
        title = { Text("Sign out?") },
        text = { Text("This removes the saved sign-in and cached chats for this gateway from this phone.") },
        confirmButton = { HQAlertButton(onClick = { confirmSignOut = false; model.signOut() }) { Text("Sign Out", color = LocalChatColors.current.danger) } },
        dismissButton = { HQAlertButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
    )
}
