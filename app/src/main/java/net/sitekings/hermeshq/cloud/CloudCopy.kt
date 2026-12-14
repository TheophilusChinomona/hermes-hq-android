package net.sitekings.hermeshq.cloud

import net.sitekings.hermeshq.BuildConfig
import java.net.URI
import java.util.Locale

/** Hermes Cloud's words, as the iPhone says them (iOS `CloudCopy`). */
object CloudCopy {
    /**
     * The Google Play build says no dollar figure and doesn't link to Nous Portal's pricing (the iPhone's App Store build
     * does the same): Hermes Cloud runs on the person's Nous account.
     */
    val storeBuild: Boolean get() = BuildConfig.FLAVOR == "play"

    const val TITLE = "Hermes Cloud"
    const val MENU_TITLE = "Hermes Cloud…"
    const val MANAGE_AGENT = "Manage Agent…"
    /** The sign-in screen's entry (iOS OnboardingCopy.Cloud). */
    const val ONBOARD_TITLE = "On Hermes Cloud"
    const val ONBOARD_TEXT = "Nous runs it for you. Just sign in."

    const val HEADING = "Hermes, in the cloud"
    const val LEAD = "Nous runs a Hermes for you, around the clock. Make one here and HQ signs you in."
    const val COST_NOTE = "Hermes Cloud runs on your Nous account. Its cost is shown in your Nous account."
    const val SIGN_IN = "Continue with Nous"
    const val SIGN_IN_NOTE = "Use the account you sign in to Nous Portal with."
    const val LOADING = "Looking for your agents…"
    const val DEMO = "Hermes Cloud isn’t part of the demo. Sign in to a gateway of your own, or with Nous, to make or manage an agent."

    data class Point(val title: String, val text: String)

    val points: List<Point> get() = listOf(
        Point("Always on", "It keeps working when your computer sleeps, or when you don’t have one."),
        Point("Nothing to set up", "No terminal, no Tailscale, no address to type. HQ signs you in."),
        if (storeBuild) Point("Runs on your Nous account", COST_NOTE)
        else Point(startsAt, "Paid from your Nous credit for the time it runs. ${CloudPrices.dollars(CloudPrices.STOPPED_PER_DAY)} a day while stopped."),
    )

    val startsAt: String get() = CloudPrices.lowestPerDay?.let { "From ${CloudPrices.dollars(it)} a day" } ?: "Paid from your Nous credit"

    const val YOUR_AGENTS = "Your Agents"
    const val NEW_AGENT = "New Agent"
    const val NEW_AGENT_DETAIL = "Pick a name and a size. Ready in a few minutes."
    const val HOME_FOOT = "Nous bills your credit once a day for the time each agent ran."
    const val CONNECT = "Connect"
    const val START = "Start"
    const val OPEN = "Open"

    const val FIRST_HEADING = "Make your first agent"
    const val FIRST_LEAD = "Pick a name and a size. Nous runs it, and HQ signs you in when it’s ready."
    const val NAME = "Name"
    const val NAME_PLACEHOLDER = "Research Bot"
    const val NAME_TAKEN = "You already have an agent with this name."
    const val SIZE = "Size"
    const val REGION = "Region"
    const val CLOSEST = "Closest to you"
    const val CREATE = "Create Agent"
    const val MANAGE = "Manage on Nous Portal"
    const val PRICES = "Prices on Nous Portal"
    const val SIGN_OUT = "Sign Out of Nous Portal"

    fun specs(size: CloudSize) = "${size.memory} · ${size.cpus} CPUs"
    fun chats(size: CloudSize) = "Up to ${size.chats} chats at once"
    fun perDay(size: CloudSize) = "About ${CloudPrices.dollars(size.perDay)} a day while it runs"
    fun costDetail(size: CloudSize) =
        "Around ${CloudPrices.dollars(CloudPrices.month(size.perDay))} a month if it never stops, ${CloudPrices.dollars(size.stoppedPerDay)} a day while stopped. " +
            "Nous bills your credit once a day for the time it actually ran; you need ${CloudPrices.dollars(CloudPrices.MINIMUM_CREDIT)} of credit to start."
    val costUnknown: String get() = if (storeBuild) COST_NOTE else "Paid from your Nous credit while it runs, and a little for storage while stopped."

    fun confirmTitle(name: String) = "Create “$name”?"
    fun confirmMessage(size: String, region: String?, price: CloudSize?): String {
        val place = listOfNotNull(size.takeIf { it.isNotEmpty() }, region).joinToString(" in ")
        val cost = when {
            storeBuild -> COST_NOTE
            price != null -> "About ${CloudPrices.dollars(price.perDay)} a day while it runs, from your Nous credit."
            else -> "It’s paid from your Nous credit while it runs."
        }
        return "$place. $cost You can stop or delete it anytime in Settings › Gateways or on Nous Portal."
    }

    // Progress
    fun settingUp(name: String) = "Building $name"
    fun connecting(name: String) = "Connecting $name"
    const val USUALLY_TAKES = "Nous is building it from scratch. This can take up to 20 minutes."
    const val CONNECT_TAKES = "This takes a few seconds, or a minute or two if it was stopped."
    const val SLOW = "Taking longer than usual. Nous is still on it."
    const val STEP_CREATE = "Ask Nous for a machine"
    fun stepBuild(name: String) = "Build and start $name"
    fun stepStart(name: String) = "Start $name"
    const val STEP_CHECK = "Check it’s answering"
    const val STEP_SIGN_IN = "Sign you in"
    fun asking(region: String?) = region?.let { "In $it" } ?: "Waiting for Nous to answer"
    const val LEAVE_NOTE = "You can close this. Nous keeps building, and Hermes Cloud picks up where it left off."

    /** "4:05", and past an hour "1:15:03". */
    fun elapsed(seconds: Long): String {
        val s = maxOf(0, seconds)
        return if (s < 3600) String.format(Locale.US, "%d:%02d", s / 60, s % 60)
        else String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    }

    const val WHILE_YOU_WAIT = "While You Wait"
    val tips: List<Point> get() = listOf(
        Point("It never sleeps", "Jobs you schedule run on time, even with your phone and computer off."),
        Point("Signs in with Nous", "Your Nous account is the key. There’s no password to keep."),
        Point("Stop it anytime", if (storeBuild) "In Settings › Gateways or on Nous Portal. $COST_NOTE"
            else "In Settings › Gateways or on Nous Portal. Stopped, it costs ${CloudPrices.dollars(CloudPrices.STOPPED_PER_DAY)} a day and keeps everything."),
        Point("Beside your other gateways", "Switch between them from the name at the top of Bots."),
    )

    /** What Nous says the agent is doing, in plain words (unknown status words show as they come). */
    fun live(agent: CloudAgent): String {
        val s = agent.status.lowercase()
        return when {
            agent.isReady -> "It’s up. Opening the door…"
            agent.isFailed -> "Nous says it failed"
            listOf("provision", "creat", "pending", "queue", "schedul", "alloc").any { s.contains(it) } -> "Nous is getting a machine ready"
            listOf("deploy", "build", "image", "install", "pull").any { s.contains(it) } -> "Installing Hermes"
            listOf("start", "boot", "launch", "initial").any { s.contains(it) } -> "Starting Hermes"
            agent.isRunning && agent.dashboardUrl == null -> "Running. Waiting for its address"
            agent.isRunning -> "Running. Waiting for it to answer"
            agent.isStopped -> "Stopped. Starting it"
            else -> "Nous says: ${CloudToolSchema.title(agent.status)}"
        }
    }

    // Done
    fun ready(name: String) = "Meet $name"
    const val READY_LEAD = "It’s running on Nous, saved with your gateways, and you’re signed in."
    fun openAgent(name: String) = "Open $name"
    const val ADDRESS = "Address"
    const val COST = "Cost"

    // Failed
    const val FAILED_TITLE = "That didn’t work"
    const val TRY_AGAIN = "Try Again"
    const val STUCK = "It’s taking longer than usual. Check the agent on Nous Portal, or try again in a minute."

    fun statusWord(agent: CloudAgent): String = when {
        agent.isSleeping && agent.dashboardUrl != null -> "Asleep"
        agent.isReady -> "Running"
        agent.isStopped -> "Stopped"
        agent.isFailed -> "Failed"
        agent.dashboardUrl == null -> "Setting up"
        else -> CloudToolSchema.title(agent.status)
    }

    fun sizeWord(key: String) = CloudToolSchema.title(key)
    fun regionWord(key: String) = CloudToolSchema.REGION_NAMES[key.lowercase()] ?: key.uppercase()

    // Managing an agent (iOS CloudAgentControls)
    const val POWER = "Power"
    const val SETTINGS_LABEL = "Settings"
    const val DETAILS = "Details"
    const val VARIABLES = "Variables"
    const val DISK = "Disk"
    const val VERSION = "Hermes"
    const val TEAM_GATEWAY = "Team Gateway"
    const val TEAM_GATEWAY_DETAIL = "Reach it from Discord, Telegram, Slack and WhatsApp. It sleeps while idle and wakes for a message."
    const val TEAM_GATEWAY_LINK = "On. Link chat accounts on Nous Portal."
    fun teamGatewayLinked(platforms: List<String>) = "Linked: ${platforms.joinToString(", ") { CloudToolSchema.title(it) }}"
    const val DELETE_TITLE = "Delete Agent"
    const val STOP_WORD = "Stop"
    const val START_WORD = "Start"
    const val RESTART_WORD = "Restart"
    const val UPDATE_WORD = "Update Hermes"
    const val RENAME_WORD = "Rename"
    const val CHANGE_SIZE = "Change Size"
    const val GROW_DISK_WORD = "Grow Disk"
    const val UNKNOWN_DISK = "Not shown"

    fun doing(action: CloudAction, enabling: Boolean? = null) = when (action) {
        CloudAction.START -> "Starting…"
        CloudAction.STOP -> "Stopping…"
        CloudAction.RESTART -> "Restarting…"
        CloudAction.DESTROY -> "Deleting…"
        CloudAction.RENAME -> "Renaming…"
        CloudAction.RESIZE -> "Changing size…"
        CloudAction.UPDATE_IMAGE -> "Updating Hermes…"
        CloudAction.UPDATE_ENV -> "Applying variables…"
        CloudAction.GROW_DISK -> "Growing the disk…"
        CloudAction.SET_FEATURE -> if (enabling == false) "Turning off Team Gateway…" else "Turning on Team Gateway…"
    }

    /** What Nous says while an action settles. */
    fun settling(action: CloudAction, agent: CloudAgent, wantsUp: Boolean): String {
        val s = agent.status.lowercase()
        return when {
            s.contains("stopping") || (s.contains("stop") && agent.isChanging) -> "Nous is stopping it…"
            listOf("resiz", "scal").any { s.contains(it) } -> "Moving to the new size…"
            listOf("deploy", "image", "pull", "install", "updat", "migrat").any { s.contains(it) } -> "Installing Hermes…"
            listOf("start", "boot", "launch", "restart").any { s.contains(it) } -> "Starting Hermes…"
            wantsUp && agent.isStopped -> "Stopped. Starting it again…"
            wantsUp && agent.isRunning && !agent.isReady -> "Running. Waiting for it to answer…"
            else -> doing(action)
        }
    }

    fun did(action: CloudAction, name: String, enabling: Boolean? = null) = when (action) {
        CloudAction.START -> "$name is running"
        CloudAction.STOP -> "$name is stopped"
        CloudAction.RESTART -> "$name restarted"
        CloudAction.DESTROY -> "$name is deleted"
        CloudAction.RENAME -> "Renamed to $name"
        CloudAction.RESIZE -> "$name has its new size"
        CloudAction.UPDATE_IMAGE -> "$name is updated"
        CloudAction.UPDATE_ENV -> "Variables applied"
        CloudAction.GROW_DISK -> "The disk is bigger"
        CloudAction.SET_FEATURE -> if (enabling == false) "Team Gateway is off" else "Team Gateway is on"
    }

    fun stillWorking(name: String) = "Nous is still working on $name. Pull down on Your Agents in a minute to see where it is."

    fun stopDetail(size: CloudSize?): String = when {
        storeBuild -> "Everything on it is kept. $COST_NOTE"
        size == null -> "Everything on it is kept. ${CloudPrices.dollars(CloudPrices.STOPPED_PER_DAY)} a day while stopped."
        else -> "Saves about ${CloudPrices.dollars(size.perDay - size.stoppedPerDay)} a day. Everything on it is kept."
    }
    fun startDetail(size: CloudSize?): String = when {
        storeBuild -> COST_NOTE
        size != null -> "About ${CloudPrices.dollars(size.perDay)} a day while it runs."
        else -> "Paid from your Nous credit while it runs."
    }
    const val RESTART_DETAIL = "Off and on again. Back in a minute or two."
    fun updateDetail(agent: CloudAgent) = when (agent.updateAvailable) {
        true -> "A newer Hermes is ready. It restarts to update."
        false -> "It runs the newest Hermes."
        null -> "Moves it to Nous’s newest Hermes. It restarts."
    }

    fun stopTitle(name: String) = "Stop $name?"
    fun stopMessage(name: String, size: CloudSize?, current: Boolean): String {
        var text = "It stops answering until you start it again. Its chats, files and settings are kept."
        if (!storeBuild && size != null) text += " Stopped, it costs ${CloudPrices.dollars(size.stoppedPerDay)} a day instead of ${CloudPrices.dollars(size.perDay)}."
        if (current) text += " HQ is using it now: its chats go quiet until it’s back."
        return text
    }
    fun restartTitle(name: String) = "Restart $name?"
    const val RESTART_MESSAGE = "Anything it’s doing stops. It’s back in a minute or two, with everything kept."
    fun updateTitle(name: String) = "Update $name?"
    const val UPDATE_MESSAGE = "Nous moves it to the newest Hermes and restarts it. This can take a few minutes. Chats, files and settings are kept."
    fun resizeTitle(name: String, to: String) = "Change $name to ${sizeWord(to)}?"
    fun resizeMessage(from: String, to: String, running: Boolean): String {
        // The Play build says no price difference (as the iPhone's App Store build).
        val price = if (storeBuild) "" else priceChange(CloudPrices.size(from), CloudPrices.size(to))?.let { "$it " } ?: ""
        return price + if (running) "It restarts to change, which takes a minute or two. Everything on it is kept." else "It takes the new size when it next starts."
    }
    /** What a new size costs or saves a day; null in the Play build or for a size the table doesn't know. */
    fun priceChange(from: CloudSize?, to: CloudSize?): String? {
        if (storeBuild || from == null || to == null) return null
        val diff = to.perDay - from.perDay
        if (kotlin.math.abs(diff) < 0.005) return "The same price."
        return if (diff > 0) "About ${CloudPrices.dollars(diff)} more a day: ${CloudPrices.dollars(to.perDay)} instead of ${CloudPrices.dollars(from.perDay)}."
        else "Saves about ${CloudPrices.dollars(-diff)} a day: ${CloudPrices.dollars(to.perDay)} instead of ${CloudPrices.dollars(from.perDay)}."
    }
    fun diskTitle(gb: Int) = "Grow the disk to $gb GB?"
    val diskMessage: String get() = if (storeBuild) "A disk can grow but never shrink. $COST_NOTE"
        else "A disk can grow but never shrink. A bigger one can cost more, running or stopped: see Prices on Nous Portal."
    const val RESIZE_LEAD = "More memory runs more chats at once. Its chats, files and settings come along."
    const val NOW = "Now"
    fun changeTo(size: String) = "Change to ${sizeWord(size)}"
    fun resizeNote(running: Boolean) = if (running) "It restarts to change, which takes a minute or two." else "It takes the new size when it next starts."

    // Variables
    const val VARIABLES_LEAD = "Settings Hermes reads when it starts, like API keys. Nous keeps the values; HQ shows only the names. Changing one restarts the agent."
    const val VARIABLES_NONE = "None yet."
    const val VARIABLES_FOOT = "Nous may not list every name. Ones you set from this phone show here."
    const val ADD_VARIABLE = "Add or Replace"
    const val VARIABLE_NAME = "Name"
    const val VARIABLE_VALUE = "Value"
    const val VARIABLE_NAME_PLACEHOLDER = "OPENAI_API_KEY"
    const val SET_VARIABLE = "Set Variable"
    const val VARIABLE_BAD_NAME = "Letters, digits and _ only, and not starting with a digit."
    fun setVariableTitle(key: String, name: String) = "Set $key on $name?"
    fun removeVariableTitle(key: String) = "Remove $key?"
    fun restartsToApply(name: String) = "$name restarts to apply it, which takes a minute or two."

    fun deleteHeading(name: String) = "Delete $name?"
    const val DELETE_LEAD = "This can’t be undone. Its chats, memory, files, jobs and settings on Nous are deleted, and Nous stops billing for it."
    fun deleteType(name: String) = "Type “$name” to confirm"
    const val DELETE_ALSO_GATEWAY = "It’s removed from your gateways on this phone too."
    const val DELETE_CURRENT = "HQ is using it now. Afterwards, switch to another gateway from the name at the top of Bots."
    fun renameTitle(name: String) = "Rename $name"
    const val RENAME_MESSAGE = "The name on Nous Portal and in HQ."

    /** "Open Research Bot", "Start and Connect", "Connect". */
    fun connectTitle(agent: CloudAgent, saved: Boolean): String = when {
        saved -> openAgent(agent.name)
        agent.isStopped && !agent.isSleeping -> "Start and Connect"
        else -> CONNECT
    }

    /** "$3.24 so far · about $33 a month". */
    fun spendLine(spend: CloudSpend?): String? {
        if (storeBuild) return null
        val parts = buildList {
            spend?.toDate?.let { add("${CloudPrices.dollars(it)} so far") }
            spend?.monthly?.let { add("about ${CloudPrices.dollars(it)} a month") }
        }
        if (parts.isEmpty()) return null
        val line = parts.joinToString(" · ")
        return line.take(1).uppercase() + line.drop(1)
    }

    /** A gateway Nous hosts (`<name>.agents.nousresearch.com`): its title menu offers Manage Agent…. */
    fun isCloud(url: String?): Boolean =
        url?.let { runCatching { URI(it).host?.lowercase() }.getOrNull() }?.endsWith(".agents.nousresearch.com") == true
}
