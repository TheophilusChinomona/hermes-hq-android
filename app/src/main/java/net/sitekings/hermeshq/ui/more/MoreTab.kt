package net.sitekings.hermeshq.ui.more

import net.sitekings.hermeshq.settings.bots.CapabilitiesScreen
import net.sitekings.hermeshq.settings.bots.CapabilityTab
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import net.sitekings.hermeshq.AppModel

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
        page == "gateway" -> {
            BackHandler(onBack = back)
            net.sitekings.hermeshq.settings.GatewayPage(model, onBack = back)
        }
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
