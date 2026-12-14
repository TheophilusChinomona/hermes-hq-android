package net.sitekings.hermeshq.notify

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.chat.Ask
import net.sitekings.hermeshq.model.BOT_CHAT_TITLE
import net.sitekings.hermeshq.sessions.sessionsCenter

/**
 * Turns what the app already watches into alerts (upstream PushPolicy/ViewingRules, local edition):
 * - a reply: a chat or Bot Chat newly unread while HQ is in the background;
 * - an approval, question or secret prompt the chat on screen isn't showing.
 * The first look at each list after sign-in only records a baseline, so signing in never floods alerts.
 */
class AlertWatcher(private val model: AppModel, private val notifier: Notifier, private val prefs: AlertPrefs) {
    private val seenReplies = HashMap<String, Double>()   // chat key → last activity alerted or baselined
    private val seenAsks = HashSet<String>()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start(scope: CoroutineScope) {
        scope.launch {
            model.sessions.collectLatest { st ->
                if (st.loading && st.rows.isEmpty()) return@collectLatest
                for (r in st.rows) {
                    if (r.isBackgroundRun || r.archived) continue
                    val key = "${r.profile}/${r.id}"
                    val prev = seenReplies.put(key, r.sortTime)
                    if (prev == null || r.sortTime <= prev || !r.unread) continue
                    // [project-mute] A project on Only When It Needs Me or Mute keeps finished replies quiet.
                    if (projectQuiet(r.cwd, r.profile)) continue
                    reply(ChatTarget(r.id, r.profile, r.displayTitle, account()), model.ownerName(r.profile), r.displayTitle, r.preview, bot = false)
                }
            }
        }
        scope.launch {
            model.roster.collectLatest { st ->
                if (st.refreshedAt == 0L) return@collectLatest
                for (b in st.bots) {
                    val c = b.canonical ?: continue
                    val stamp = c.lastActive ?: continue
                    val key = "${b.profile}/${c.openId}"
                    val prev = seenReplies.put(key, stamp)
                    if (prev == null || stamp <= prev || b.meta.hidden || !c.holdsMessages) continue
                    reply(ChatTarget(c.openId, b.profile, b.name, account()), b.name, BOT_CHAT_TITLE, c.preview, bot = true)
                }
            }
        }
        scope.launch {
            model.phase.flatMapLatest { p ->
                if (p is AppModel.Phase.SignedIn) model.requests?.open ?: emptyFlow() else flowOf(emptyList())
            }.collectLatest { asks ->
                seenAsks.retainAll(asks.map { it.id }.toSet())
                for (a in asks) if (seenAsks.add(a.id)) ask(a)
            }
        }
    }

    private fun projectQuiet(cwd: String?, profile: String): Boolean = runCatching {
        model.sessionsCenter(notifier.context).notifyLevel(cwd, profile) != net.sitekings.hermeshq.sessions.ProjectNotify.ALL
    }.getOrDefault(false)

    fun reset() { seenReplies.clear(); seenAsks.clear() }

    private fun viewing(key: String) = model.foreground && model.openChatKey == key

    /** [all-gateways] The gateway these alerts come from (the one in use): a tap after a switch goes back to it. */
    private fun account(): String? = model.connection?.http?.account?.key

    private fun reply(target: ChatTarget, sender: String, chat: String, text: String?, bot: Boolean) {
        if (viewing(target.key) || prefs.isMuted(target.accountKey, target.profile)) return
        val who = NotificationWho(sender, chat, bot = bot)
        if (model.foreground) {
            // On screen, another chat's finished reply is the app's own notice: the peek, with the words a banner
            // would carry (the reply as plain text, masked and clipped, and the chat's title).
            val copy = NotificationText.notification("message.complete", who, text)
            model.peek.show(PeekAlert(sender.ifEmpty { "New reply" }, if (text.isNullOrBlank()) "" else copy.body, copy.subtitle, target))
            return
        }
        val copy = NotificationText.notification("message.complete", who, text, previews = prefs.previews.value)
        notifier.post(copy, target, needsYou = false, reply = true)
    }

    private fun ask(a: Ask) {
        val chat = model.chatForRuntime(a.sessionId)
        val target = chat?.let { ChatTarget(it.storedId, it.profile, it.title, account()) }
        if (target != null && viewing(target.key)) return
        val sender = chat?.let { model.ownerName(it.profile) } ?: ""
        val who = NotificationWho(sender, chat?.title ?: "", bot = true)
        val previews = prefs.previews.value
        when (a) {
            is Ask.Approval -> {
                val copy = NotificationText.notification("approval.request", who, a.command, body = a.description, previews = previews)
                val summary = NotificationText.commandSummary(a.command)
                notifier.post(copy, target, needsYou = true,
                    approve = if (previews && NotificationText.approvable(summary)) Notifier.ApprovalAction(a.id) else null)
            }
            is Ask.Clarify -> notifier.post(
                NotificationText.notification("input", who, a.questions.firstOrNull()?.text, previews = previews), target, needsYou = true)
            is Ask.Value -> notifier.post(
                NotificationText.notification("input", who, a.title, previews = previews), target, needsYou = true)
        }
    }
}
