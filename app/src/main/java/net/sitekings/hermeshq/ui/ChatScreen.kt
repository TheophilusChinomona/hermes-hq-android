package net.sitekings.hermeshq.ui
import net.sitekings.hermeshq.ui.chat.SwipeLeftEdge
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.VerifiedUser
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import net.sitekings.hermeshq.ui.menus.MessageHoldMenu
import net.sitekings.hermeshq.chat.Ask
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import net.sitekings.hermeshq.ui.kit.BubbleShape
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.RequestCenter
import net.sitekings.hermeshq.chat.ToolWords
import net.sitekings.hermeshq.chat.attachments.AttachmentHydration
import net.sitekings.hermeshq.ui.attachments.AttachButton
import net.sitekings.hermeshq.ui.attachments.AttachmentTray
import net.sitekings.hermeshq.ui.attachments.ChatMediaContext
import net.sitekings.hermeshq.ui.attachments.LocalChatMedia
import net.sitekings.hermeshq.ui.attachments.MessageAttachments
import net.sitekings.hermeshq.ui.attachments.rememberTray
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.chat.ChatDrafts
import net.sitekings.hermeshq.chat.ChatTime
import net.sitekings.hermeshq.chat.LinkText
import net.sitekings.hermeshq.chat.SendMode
import net.sitekings.hermeshq.chat.SlashCatalog
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.ui.chat.*

/**
 * A chat (spec 03, 04, 06, 1x-menus, 3x-composer): newest at the bottom with day and time lines, bubble runs and
 * activity rows; the agent's open questions docked above the composer; the queue; and the composer pill. `sheets` is
 * shared with the top bar (title menu, ⋯).
 */
@Composable
fun ChatScreen(
    chat: ChatSession, requests: RequestCenter?,
    sheets: ChatSheets = remember(chat) { ChatSheets() },
    head: Head = Head.default(chat.profile),
    model: AppModel? = null,
    botChat: Boolean = false,
    onOpenChat: (storedId: String, title: String) -> Unit = { _, _ -> },
) {
    val state by chat.state.collectAsState()
    val openAsks by (requests?.open ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<Ask>()) }).collectAsState()
    val reqNotice by (requests?.notices ?: remember { kotlinx.coroutines.flow.MutableStateFlow<Pair<String, String>?>(null) }).collectAsState()
    val asks = openAsks.filter { it.sessionId == chat.runtimeId }
    val undeliveredAsks by (requests?.undelivered ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptySet<String>()) }).collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { AppPrefs.get(ctx) }
    val sendOnEnter by prefs.sendOnEnter.collectAsState()
    val textSize by prefs.chatTextSize.collectAsState()
    val drafts = remember { ChatDrafts.get(ctx) }
    val composer = remember(chat) { ComposerState(drafts.read(chat.draftKey)) }
    // [cards] The chat's ask, draft and alert cards: their answers go out through the normal send path; words they
    // wait for are typed in the strip over the field.
    fun closeCardStrip() {
        if (composer.cardStrip == null) return
        composer.cardStrip = null
        composer.set(composer.beforeStrip)
    }
    // [proactive-deck] Started, hidden and expired deck cards, kept per bot and told to the plugin (nothing leaves the demo).
    val deckStore = remember { net.sitekings.hermeshq.chat.cards.ProactiveDeckStore.get(ctx) }
    val deckScope = "${chat.accountKey}|${chat.profile}"
    val deckQuery = remember(chat) { net.sitekings.hermeshq.ui.profiles.scopeQuery(chat.profile)?.let { listOf("profile" to it) } ?: emptyList() }
    val deckClient = remember(chat) {
        val conn = chat.voiceConnection
        if (conn.http.isDemo) null else net.sitekings.hermeshq.chat.cards.ProactiveDeckStore.Client { method, path, query ->
            conn.http.request(method, path, query).let { it.status to it.body }
        }
    }
    val cards = remember(chat) {
        net.sitekings.hermeshq.ui.chat.cards.CardBoard(
            send = { text -> chat.send(text) },
            photo = if (chat.voiceConnection.http.isDemo) null else net.sitekings.hermeshq.ui.chat.cards.CardPhotos::load,
            deckHide = { task -> deckStore.hide(task.id, deckScope, deckClient, deckQuery, timed = !net.sitekings.hermeshq.ui.chat.cards.CardA11y.screenReader(ctx)) },
            deckUndo = { id ->
                deckStore.undoHide(id, deckScope, deckClient, deckQuery) { restored ->
                    if (!restored) android.widget.Toast.makeText(ctx, net.sitekings.hermeshq.chat.cards.ProactiveDeckCards.UNDO_FAILED_WORDS, android.widget.Toast.LENGTH_SHORT).show()
                }
            },
            deckStart = { text -> chat.send(text, mode = net.sitekings.hermeshq.chat.SendMode.QUEUE) },
            open = { uri -> runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(uri.toString()))) } },
            openStrip = { strip ->
                if (composer.cardStrip == null) composer.beforeStrip = if (composer.editingMessage != null || composer.editingQueued != null) drafts.read(chat.draftKey) else composer.text
                composer.editingMessage = null; composer.editingQueued = null
                composer.cardStrip = strip
                composer.set(strip.initial)
            },
            closeStrip = { rowId -> if (composer.cardStrip?.rowId == rowId) closeCardStrip() },
            activeStrip = { composer.cardStrip?.rowId },
        )
    }
    val cardState = remember(state.messages, state.queuedText) { net.sitekings.hermeshq.ui.chat.cards.CardState.of(state.messages, state.queuedText) }
    if (cards.state !== cardState) cards.state = cardState
    val deckRevision by deckStore.revision.collectAsState()
    val deckInput = remember(state.messages, state.queuedText, deckRevision) { deckStore.rowsInput(state.messages, state.queuedText, deckScope) }
    if (cards.deck != deckInput) cards.deck = deckInput
    val hasDeck = state.messages.any { m -> m.parts.any { it is Part.Tool && it.toolName == net.sitekings.hermeshq.chat.cards.ProactiveDeckCards.TOOL } }
    LaunchedEffect(chat, hasDeck) { if (hasDeck && deckClient != null) deckStore.sync(deckClient, deckQuery, deckScope) }
    androidx.compose.runtime.DisposableEffect(chat) { onDispose { deckStore.closeHideOffer(deckScope) } }
    val voice = net.sitekings.hermeshq.ui.voice.rememberChatVoice(chat, requests, composer) // [voice]
    val botName = net.sitekings.hermeshq.ui.menus.LocalBotName.current
    var toolSheet by remember(chat) { mutableStateOf<Part.Tool?>(null) }
    // The activity shelf: helpers, background commands and teammate waits, read while this chat shows.
    val chatActivity = remember(chat) { net.sitekings.hermeshq.chat.ChatActivity(chat, net.sitekings.hermeshq.chat.TeammateDismissals(ctx)) }
    LaunchedEffect(chatActivity) { chatActivity.run() }
    val shelfState by chatActivity.state.collectAsState()
    var activity by remember(chat) { mutableStateOf<List<Part.Tool>?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, SlashCatalog.Confirmation>?>(null) }
    var confirmEdit by remember { mutableStateOf<Pair<String, String>?>(null) }
    var findQuery by remember(chat) { mutableStateOf("") }
    var findIndex by remember(chat) { mutableStateOf(0) }
    // Appearance › Chats and Settings › Chat (ui/chat/ChatLook.kt): bubbles, background, colour, links, swipe, threads.
    val look = remember { net.sitekings.hermeshq.settings.ChatLookPrefs.get(ctx) }
    val corners by look.bubbleCorners.collectAsState()
    val bubbleStyle by look.bubbleStyle.collectAsState()
    val plainReplies by look.plainReplies.collectAsState()
    val appColour by look.messageColour.collectAsState()
    val botColours by look.botColoursChanged.collectAsState()
    val chatBackdrop by look.chatBackdrop.collectAsState()
    val appBackdrop by look.appBackdrop.collectAsState()
    val linkChoice by look.linkBrowser.collectAsState()
    val swipeLeft by look.chatSwipeLeft.collectAsState()
    val sendWhileBusy by look.sendWhileBusy.collectAsState()
    val composerStyle by look.composerStyle.collectAsState()
    val reactionsOn by prefs.messageReactions.collectAsState()
    val dark = LocalHQDark.current
    val backdrop = net.sitekings.hermeshq.settings.ChatLookPrefs.chatShows(chatBackdrop, appBackdrop)
    val baseColors = LocalChatColors.current
    val chatColors = remember(baseColors, appColour, botColours, head.color, dark) {
        val face = net.sitekings.hermeshq.settings.MessageColour.Face(Head.FILL[head.color] ?: 0xFF078267)
        val bot = look.botColour(chat.accountKey, chat.profile)
        val paint = net.sitekings.hermeshq.settings.BotMessageColour.effective(appColour, bot, face) ?: appColour
        paint.argb(dark)?.let { baseColors.copy(userBubble = Color(it), onUserBubble = Color.White) } ?: baseColors
    }
    val chatLook = net.sitekings.hermeshq.ui.chat.ChatLook(corners.dp, bubbleStyle, plainReplies, backdrop != null, reactionsOn)
    val linkHandler = remember(linkChoice) { net.sitekings.hermeshq.ui.chat.ChatLinkHandler(ctx, linkChoice) }
    // Message Reactions: the bot learns the switch once it has been used (`display.message_reactions`).
    LaunchedEffect(chat, reactionsOn, state.loading) {
        if (!state.loading) chat.mirrorReactionsSwitch(reactionsOn, prefs.messageReactionsTouched, look.reactionsWritten(chat.accountKey, chat.profile)) { on ->
            look.noteReactionsWritten(chat.accountKey, chat.profile, on)
        }
    }
    // Threads (upstream 3x-threads): those started from this chat on this phone, read from the gateway.
    val threadLinks = remember { net.sitekings.hermeshq.chat.ThreadLinks.get(ctx) }
    var threads by remember(chat) { mutableStateOf(emptyList<net.sitekings.hermeshq.chat.ChatThread>()) }
    var threadTick by remember(chat) { mutableStateOf(0) }
    LaunchedEffect(chat, threadTick) {
        val mine = threadLinks.of(chat.accountKey, chat.profile, chat.storedId).takeLast(12)
        if (mine.isEmpty()) return@LaunchedEffect
        val titles = model?.sessions?.value?.rows.orEmpty().associate { it.id to it.title }
        threads = mine.map { l ->
            val read = runCatching { net.sitekings.hermeshq.chat.ThreadWire.read(chat, l.storedId, l.profile) }.getOrNull()
            net.sitekings.hermeshq.chat.ChatThread(
                l.storedId, titles[l.storedId], l.startedAt, l.anchorMessageId, l.anchorRow ?: read?.second,
                read?.first ?: threads.firstOrNull { it.storedId == l.storedId }?.messages.orEmpty(),
            )
        }
        // A thread still waiting for its answer is read again in a while.
        if (threads.any { it.spoken.lastOrNull()?.role == ChatMessage.Role.USER }) { kotlinx.coroutines.delay(15_000); threadTick++ }
    }
    // A thread just started here: its own chat sends the first words once open.
    LaunchedEffect(chat) { net.sitekings.hermeshq.chat.ThreadLinks.takeFirstSend(chat.storedId)?.let { chat.send(it) } }
    // [first-run] Say Hello opened this chat: once it has loaded, its Hermes is asked (no bubble) to write the first words.
    var firstWords by remember(chat) { mutableStateOf<net.sitekings.hermeshq.ui.onboarding.FirstWordsBeat?>(null) }
    LaunchedEffect(chat) {
        if (!net.sitekings.hermeshq.onboarding.FirstRun.takeGreeting(chat.accountKey, chat.storedId)) return@LaunchedEffect
        val ready = chat.state.first { !it.loading }
        if (net.sitekings.hermeshq.onboarding.FirstRun.greets(ready.busy, ready.queued.size, composer.text, ready.messages.lastOrNull()?.role == ChatMessage.Role.USER)) {
            // Starters at once; the ping card once the greeting lands (upstream ArrivalFirstWords).
            firstWords = net.sitekings.hermeshq.ui.onboarding.FirstWordsBeat(
                ready.messages.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }?.id, ready.messages.lastOrNull { it.role == ChatMessage.Role.USER }?.id,
            )
            chat.sendHidden(net.sitekings.hermeshq.onboarding.FirstRunCopy.GREETING_PROMPT)
        }
    }
    LaunchedEffect(firstWords, state, composer.text) { firstWords?.update(state, composer.text) }

    fun toast(text: String) = Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show()
    LaunchedEffect(state.notice) { state.notice?.let { toast(it); chat.consumeNotice() } }
    LaunchedEffect(state.switchNotice) {
        val n = state.switchNotice ?: return@LaunchedEffect
        if (!n.endsWith("…")) { toast(n); chat.consumeSwitchNotice() }
    }
    LaunchedEffect(reqNotice) {
        val n = reqNotice ?: return@LaunchedEffect
        if (n.first == chat.runtimeId) toast(n.second)
        requests?.consumeNotice()
    }
    LaunchedEffect(state.draftReturn) { state.draftReturn?.let { if (composer.text.isBlank() && composer.cardStrip == null) composer.set(it); chat.consumeDraftReturn() } }
    // The draft is kept per chat as it is typed (a moment after the last key).
    LaunchedEffect(composer.text, composer.editingMessage, composer.editingQueued, composer.cardStrip) {
        if (composer.editingMessage != null || composer.editingQueued != null || composer.cardStrip != null) return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        drafts.write(chat.draftKey, composer.text)
    }
    LaunchedEffect(state.screenAsk) {
        when (val a = state.screenAsk ?: return@LaunchedEffect) {
            is ChatSession.ScreenAsk.Models -> { sheets.modelsQuery = a.query; sheets.models = true }
            ChatSession.ScreenAsk.Commands -> sheets.commands = true
            is ChatSession.ScreenAsk.NewChat -> model?.botFor(chat.profile)?.let { bot ->
                runCatching { model.newChat(bot) }.onSuccess { id ->
                    if (a.words.isNotBlank()) drafts.write(chat.draftKey.substringBeforeLast('|') + "|" + id, a.words)
                    onOpenChat(id, "New Chat")
                }.onFailure { toast("Couldn’t start a new chat.") }
            }
        }
        chat.consumeScreenAsk()
    }
    LaunchedEffect(sheets.insert) {
        val words = sheets.insert ?: return@LaunchedEffect
        if (words.startsWith("/") && !words.contains('\n')) composer.insertCommand(words.trim()) else composer.set(if (composer.text.isBlank()) words else composer.text.trimEnd() + "\n" + words)
        sheets.insert = null
    }
    LaunchedEffect(sheets.editing) {
        val m = sheets.editing ?: return@LaunchedEffect
        drafts.write(chat.draftKey, composer.text)
        composer.editingQueued = null
        composer.editingMessage = m.id
        composer.set(m.text)
        sheets.editing = null
    }

    val list = remember(state.messages) { state.messages.filter { it.parts.isNotEmpty() || it.error != null || it.attachmentRefs.isNotEmpty() || it.localAttachments.isNotEmpty() } }
    val now = remember(state.messages) { System.currentTimeMillis() / 1000.0 }
    val layout = remember(list) { ChatTime.layout(list, now) }
    val reversed = remember(list) { list.asReversed() }
    val media = remember(chat) { chat.attachments?.let { ChatMediaContext(it, chat.profile, chat.storedId, chat.attachmentScope) } }
    val tray = rememberTray(media)
    val listState = rememberLazyListState()
    val latestReplyId = list.lastOrNull { it.role == ChatMessage.Role.ASSISTANT && !it.systemNotice }?.id

    // New Messages: where an unread chat's replies start, as it was when opened.
    val unreadAtOpen = remember(chat) { model?.sessions?.value?.rows?.firstOrNull { it.id == chat.storedId && it.profile == chat.profile }?.unread == true }
    var unreadFrom by remember(chat) { mutableStateOf<String?>(null) }
    LaunchedEffect(unreadAtOpen, list.isNotEmpty()) {
        if (unreadAtOpen && unreadFrom == null && list.isNotEmpty()) {
            val lastUser = list.indexOfLast { it.role == ChatMessage.Role.USER }
            unreadFrom = list.drop(lastUser + 1).firstOrNull { it.role == ChatMessage.Role.ASSISTANT }?.id
        }
    }
    // Follows the newest reply while at the bottom; otherwise counts what arrived below for ↓.
    var seenCount by remember(chat) { mutableStateOf(list.size) }
    val atBottom = listState.firstVisibleItemIndex <= 1
    LaunchedEffect(list.lastOrNull()?.id, list.lastOrNull()?.parts?.size) {
        if (atBottom) { listState.animateScrollToItem(0); seenCount = list.size }
    }
    LaunchedEffect(atBottom) { if (atBottom) seenCount = list.size }

    // Find in chat: the messages holding the words, newest first.
    val matches = remember(list, findQuery) {
        val q = findQuery.trim()
        if (q.isEmpty()) emptyList() else net.sitekings.hermeshq.chat.ChatFind.matches(q, list, skip = state.slashCommands.keys).asReversed()
    }
    LaunchedEffect(matches, findIndex) {
        val id = matches.getOrNull(findIndex) ?: return@LaunchedEffect
        val i = reversed.indexOfFirst { it.id == id }
        if (i >= 0) listState.animateScrollToItem(i + if (unreadFrom != null && reversed.indexOfFirst { it.id == unreadFrom } < i) 1 else 0)
    }

    fun sendNow(mode: SendMode) {
        // [cards] The strip over the field: the words are the card's answer (or go back onto it).
        composer.cardStrip?.let { strip ->
            val words = composer.text.trim()
            if (words.isEmpty()) return
            closeCardStrip()
            strip.submit(words)
            return
        }
        // Reply in Thread: these words start a thread under the held message and open its chat.
        sheets.threadFrom?.let { from ->
            // A picker can return before the composer has observed the parent chat's tray.
            if (media?.center?.tray(media.chatKey)?.value?.isNotEmpty() == true) return
            val words = LinkText.withLinks(composer.text.trim(), composer.links)
            if (words.isBlank()) return
            sheets.threadFrom = null
            composer.set(""); composer.links = emptyList(); drafts.write(chat.draftKey, "")
            scope.launch {
                runCatching { net.sitekings.hermeshq.chat.ThreadWire.start(chat, from) }.onSuccess { id ->
                    threadLinks.add(chat.accountKey, net.sitekings.hermeshq.chat.BotThreadLink(id, chat.profile, chat.storedId, System.currentTimeMillis() / 1000.0, from.reactionTarget, from.id))
                    net.sitekings.hermeshq.chat.ThreadLinks.holdFirstSend(id, words)
                    onOpenChat(id, net.sitekings.hermeshq.chat.ThreadRules.DEFAULT_TITLE)
                }.onFailure { e ->
                    if (composer.text.isBlank()) composer.set(words)
                    toast("Couldn’t start a thread. " + ((e as? net.sitekings.hermeshq.net.GatewayError)?.friendly ?: e.message.orEmpty()))
                }
            }
            return
        }
        if (!tray.ready) return
        // takeForSend checks the live tray, including picks staged after Send was rendered.
        val items = media?.center?.takeForSend(media.chatKey).orEmpty()
        if (items.isEmpty() && (!tray.isEmpty || media?.center?.tray(media.chatKey)?.value?.isNotEmpty() == true)) return
        val text = LinkText.withLinks(composer.text.trim(), composer.links)
        if (text.isBlank() && items.isEmpty()) return
        chat.send(text, items, mode)
        composer.set(""); composer.links = emptyList()
        drafts.write(chat.draftKey, "")
    }
    fun saveEdit() {
        if (composer.cardStrip != null) return sendNow(SendMode.AUTO)
        val text = composer.text.trim()
        composer.editingQueued?.let { i -> chat.editQueued(i, text); composer.editingQueued = null; composer.set(drafts.read(chat.draftKey)); return }
        val id = composer.editingMessage ?: return
        val index = state.messages.indexOfFirst { it.id == id }
        val later = index >= 0 && state.messages.drop(index + 1).any { it.role == ChatMessage.Role.USER }
        if (later) { confirmEdit = id to text; return }
        if (!chat.edit(id, text)) toast("This message can’t be edited.")
        composer.editingMessage = null; composer.set(drafts.read(chat.draftKey))
    }
    fun pickCommand(row: SlashCatalog.Row, catalog: net.sitekings.hermeshq.chat.CommandsCatalog?) {
        when (SlashCatalog.pickAction(row, catalog)) {
            SlashCatalog.PickAction.SEND -> {
                if (SlashCatalog.drawerQuery(composer.text) != null) composer.set("")
                val c = SlashCatalog.confirmation(row.command, state.model.yolo)
                if (c != null) confirm = row.command to c else chat.runSlash(row.command)
            }
            SlashCatalog.PickAction.MODELS -> { if (SlashCatalog.drawerQuery(composer.text) != null) composer.set(""); sheets.models = true }
            SlashCatalog.PickAction.INSERT -> composer.insertCommand(row.command)
        }
    }
    val rowActions = remember(chat) {
        RowActions(
            onTool = { toolSheet = it }, onActivity = { activity = it },
            onRetry = { chat.sendAgain(it.id) }, onRegenerate = { if (!chat.regenerate()) toast("This reply can’t be regenerated.") },
            onRemoveReaction = { m ->
                m.reactions.firstOrNull { it.isMine }?.let { r ->
                    if (chat.canReact(m.id, true)) scope.launch { runCatching { chat.react(m.id, r.emoji) }.onFailure { toast("Couldn’t React") } }
                }
            },
        )
    }

    // [page-talk] A page opened from this chat talks back to it (after the person's Send): its buttons as a hidden turn
    // (no bubble, upstream `sendHidden`), a comment as your message with its short words in the bubble.
    val pageTalk = remember(chat, botName) {
        net.sitekings.hermeshq.ui.render.PageTalkTarget(botName, send = { words -> chat.sendHidden(words) }, comment = { text, display -> chat.send(text, display) })
    }
    val threadTint = Color(Head.FILL[head.color] ?: 0xFF078267)
    // Each thread under the message it hangs under (open or folded); threads with nothing to hang under at the foot.
    val threadRows = remember(threads, list) {
        val by = net.sitekings.hermeshq.chat.ThreadRules.byAnchor(threads, list)
        by.entries.associate { (i, ts) -> list[i].id to ts.map { it to net.sitekings.hermeshq.chat.ThreadRules.isOpen(it, i, list) } } to
            net.sitekings.hermeshq.chat.ThreadRules.unanchored(threads, list)
    }

    CompositionLocalProvider(LocalChatMedia provides media, LocalChatSheets provides sheets, net.sitekings.hermeshq.ui.render.LocalPageTalk provides pageTalk, LocalChatTextScale provides textSize.scale,
        LocalChatColors provides chatColors, net.sitekings.hermeshq.ui.chat.LocalChatLook provides chatLook,
        LocalActivityChat provides chat,
        androidx.compose.ui.platform.LocalUriHandler provides linkHandler,
        net.sitekings.hermeshq.ui.menus.LocalOpenChat provides { id -> onOpenChat(id, "New Chat") },
        net.sitekings.hermeshq.ui.voice.LocalChatVoice provides voice, // [voice] LocalChatVoice
        net.sitekings.hermeshq.ui.chat.cards.LocalCards provides cards) {
    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
    // On short IME viewports let media scroll with the queue and approval cards, not the input.
    val dockMedia = maxHeight < 360.dp
    val stagedMedia: @Composable () -> Unit = { media?.let { AttachmentTray(it, tray) } }
    ChatViewport(Modifier.fillMaxSize(), transcript = {
        if (sheets.finding) FindBar(findQuery, { findQuery = it; findIndex = 0 }, net.sitekings.hermeshq.chat.ChatFind.countText(findIndex.takeIf { matches.isNotEmpty() }, matches.size, findQuery, state.olderAvailable), matches.size,
            onPrev = { if (matches.isNotEmpty()) findIndex = (findIndex + 1) % matches.size },
            onNext = { if (matches.isNotEmpty()) findIndex = (findIndex - 1 + matches.size) % matches.size },
            onClose = { sheets.finding = false; findQuery = "" })
        Box(Modifier.weight(1f).fillMaxWidth()) {
            backdrop?.let { net.sitekings.hermeshq.ui.chat.ChatBackdropView(it, dark, ctx, Modifier.matchParentSize()) }
            when {
                state.loading && state.messages.isEmpty() -> net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.align(Alignment.Center))
                state.loadError != null && state.messages.isEmpty() -> ErrorState(state.loadError!!) { chat.retryOpen() }
                state.messages.isEmpty() -> EmptyState("No messages yet", "Say hello.")
                else -> LazyColumn(Modifier.fillMaxSize(), state = listState, reverseLayout = true, contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp)) {
                    threadRows.second.forEach { t ->
                        item(key = "thread-" + t.storedId) {
                            net.sitekings.hermeshq.ui.chat.ThreadBlock(t, true, threadTint) { onOpenChat(t.storedId, net.sitekings.hermeshq.chat.ThreadRules.name(t)) }
                        }
                    }
                    items(reversed, key = { it.id }) { m ->
                        Column {
                            if (m.id == unreadFrom) UnreadMarker()
                            MessageHoldMenu(chat, m) { onHold ->
                                MessageRow(
                                    m, layout[m.id], state.slashCommands[m.id], highlight = m.id in matches, current = matches.getOrNull(findIndex) == m.id,
                                    latestReply = m.id == latestReplyId && !state.busy, actions = rowActions, onHold = onHold,
                                )
                            }
                            threadRows.first[m.id]?.forEach { (t, open) ->
                                net.sitekings.hermeshq.ui.chat.ThreadBlock(t, open, threadTint) { onOpenChat(t.storedId, net.sitekings.hermeshq.chat.ThreadRules.name(t)) }
                            }
                        }
                    }
                    if (state.olderAvailable) item(key = "older") {
                        Box(Modifier.fillMaxWidth().padding(8.dp), Alignment.Center) {
                            if (state.loadingOlder) net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(22.dp))
                            else TextButton(onClick = { chat.loadOlder() }) { Text("Load Earlier Messages") }
                        }
                    }
                }
            }
            SwipeLeftEdge(swipeLeft) {
                when (swipeLeft) {
                    net.sitekings.hermeshq.settings.ChatSwipeLeft.CHATS -> sheets.botChats = true
                    net.sitekings.hermeshq.settings.ChatSwipeLeft.SIDE_QUESTION -> if (!composer.text.startsWith("/btw")) composer.set("/btw " + composer.text)
                    net.sitekings.hermeshq.settings.ChatSwipeLeft.THREADS -> sheets.threads = true
                    net.sitekings.hermeshq.settings.ChatSwipeLeft.OFF -> {}
                }
            }
            if (!atBottom && list.isNotEmpty()) JumpButton(
                (list.size - seenCount).coerceAtLeast(0), Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 8.dp),
            ) { scope.launch { listState.animateScrollToItem(0) } }
        }
    }, docks = {
        ActivityPill(shelfState) { sheets.shelf = true }
        firstWords?.let { beat ->
            net.sitekings.hermeshq.ui.onboarding.ArrivalFirstWordsDock(beat) { text ->
                if (composer.text.isEmpty()) { beat.finish(); chat.send(text) }
            }
        }
        QueueCard(
            state.queuedText, state.queued, state.queuePaused,
            onSendNow = { chat.sendQueuedNow(it) },
            onEdit = { i -> drafts.write(chat.draftKey, composer.text); composer.editingMessage = null; composer.editingQueued = i; composer.set(state.queuedText.getOrElse(i) { "" }) },
            onDelete = { chat.removeQueued(it) }, onResume = { chat.resumeQueue() },
            server = state.serverQueue, serverHeld = state.serverQueueHeld, running = state.busy,
            onSteerServer = { chat.steerServerQueued(it) }, onDeleteServer = { chat.deleteServerQueued(it) },
        )
        val firstAsk = asks.firstOrNull()
        if (firstAsk == null && chat.runtimeId in undeliveredAsks) UndeliveredQuestionNote()
        firstAsk?.let { ask ->
            when (ask) {
                is Ask.Approval -> {
                    LaunchedEffect(ask.id) { requests?.markApprovalDisplayed(ask) }
                    ApprovalCard(ask) { choice -> requests?.answerApproval(ask, choice) }
                }
                is Ask.Clarify -> ClarifyDock(ask, requests!!)
                is Ask.Value -> ValueSheet(ask) { v -> requests?.answerValue(ask, v) }
            }
        }
        if (dockMedia) stagedMedia()
        net.sitekings.hermeshq.ui.voice.VoiceAboveComposer(voice) // [voice] notices, Read Aloud strip, memo drafts
    }, composer = {
        net.sitekings.hermeshq.ui.voice.VoiceComposerFrame(voice) { // [voice] Talk bar, memo/dictation rows, held memo
        ChatComposer(
            chat, composer, botName, busy = state.busy, sendOnEnter = sendOnEnter,
            hasAttachments = !tray.isEmpty, attachmentsReady = tray.ready,
            onPlus = { if (sheets.threadFrom == null) sheets.add = true }, onSend = ::sendNow, onStop = { chat.stop() }, onSaveEdit = ::saveEdit,
            onCancelEdit = {
                if (composer.cardStrip != null) closeCardStrip()
                else { composer.editingQueued = null; composer.editingMessage = null; composer.set(drafts.read(chat.draftKey)) }
            },
            onPickCommand = ::pickCommand,
            defaultMode = when (sendWhileBusy) {
                net.sitekings.hermeshq.settings.SendWhileBusy.AUTO -> SendMode.AUTO
                net.sitekings.hermeshq.settings.SendWhileBusy.STEER -> SendMode.STEER
                net.sitekings.hermeshq.settings.SendWhileBusy.QUEUE -> SendMode.QUEUE
            },
            style = composerStyle, threadFrom = sheets.threadFrom, onCancelThread = { sheets.threadFrom = null },
            onCommands = { sheets.commands = true }, modelPill = state.model.pill, onModel = { sheets.models = true },
            attachmentTray = if (dockMedia) null else stagedMedia,
        )
        } // [/voice]
    })
    }

    if (sheets.usage) net.sitekings.hermeshq.ui.chat.UsageLimitsSheet(chat) { sheets.usage = false }
    if (sheets.prices) net.sitekings.hermeshq.ui.chat.ModelPricesSheet(chat) { sheets.prices = false }
    if (sheets.shelf) {
        val liveSteps = if (state.busy) ActivityPresentation.replySteps(state.messages) else null
        ActivityShelfSheet(chatActivity, liveSteps, onSteps = { sheets.shelf = false; sheets.steps = it }) { sheets.shelf = false }
    }
    if (sheets.add && sheets.threadFrom == null) AddSheet(chat, media, head, sheets) { sheets.add = false }
    if (sheets.commands) CommandsSheet(chat, botChat, ::pickCommand) { sheets.commands = false }
    if (sheets.models) ModelsSheet(chat, botName, sheets.modelsQuery) { sheets.models = false; sheets.modelsQuery = null }
    if (sheets.thinking) ThinkingSheet(chat, head, sheets) { sheets.thinking = false }
    if (sheets.link) LinkDialog(onAttach = { url -> sheets.link = false; if (url !in composer.links) composer.links = composer.links + url }) { sheets.link = false }
    if (sheets.info) ChatInfoSheet(chat, botName, onPullRequest = { focus -> sheets.info = false; sheets.pullRequest = focus }) { sheets.info = false }
    sheets.pullRequest?.let { focus -> net.sitekings.hermeshq.ui.chat.ChatPullRequestCard(net.sitekings.hermeshq.ui.chat.LocalChatPullRequest.current, focus) { sheets.pullRequest = null } }
    cards.thread?.let { (title, messages) -> net.sitekings.hermeshq.ui.chat.cards.CardThreadSheet(title, messages) { cards.thread = null } }
    cards.productPage?.let { page -> CompositionLocalProvider(net.sitekings.hermeshq.ui.chat.cards.LocalCards provides cards) { net.sitekings.hermeshq.ui.chat.cards.ProductPageSheet(page) { cards.productPage = null } } }
    cards.travelPage?.let { page -> CompositionLocalProvider(net.sitekings.hermeshq.ui.chat.cards.LocalCards provides cards) { net.sitekings.hermeshq.ui.chat.cards.TravelPageSheet(page) { cards.travelPage = null } } }
    if (sheets.threads) net.sitekings.hermeshq.ui.chat.ThreadsSheet(threads, onOpen = { t -> sheets.threads = false; onOpenChat(t.storedId, net.sitekings.hermeshq.chat.ThreadRules.name(t)) }) { sheets.threads = false }
    if (sheets.prompts) PromptsSheet(composer.text, onInsert = { sheets.insert = it }) { sheets.prompts = false }
    if (sheets.botChats && model != null) BotChatsSheet(model, chat.profile, botName, chat.storedId, onOpen = onOpenChat) { sheets.botChats = false }
    // The full Bot Info (model, instructions, skills, organize), the same page as Bots › Bot Info.
    if (sheets.botInfo && model != null) net.sitekings.hermeshq.settings.bots.BotInfoSheet(model, chat.profile) { sheets.botInfo = false }
    sheets.workspace?.let { kind -> WorkspaceSheet(chat, remember(chat) { chat.workspace() }, kind) { sheets.workspace = null } }
    toolSheet?.let { t -> ActivitySheet(listOf(t)) { toolSheet = null } }
    activity?.let { ActivitySheet(it) { activity = null } }
    sheets.steps?.let { ActivitySheet(it) { sheets.steps = null } }
    }
    confirm?.let { (command, c) ->
        HQAlertDialog(
            onDismissRequest = { confirm = null }, title = { Text(c.title) }, text = { Text(c.message) },
            confirmButton = { HQAlertButton(onClick = { confirm = null; chat.runSlash(command) }) { Text(c.button, color = LocalChatColors.current.danger) } },
            dismissButton = { HQAlertButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
    confirmEdit?.let { (id, text) ->
        HQAlertDialog(
            onDismissRequest = { confirmEdit = null }, title = { Text("Send Edit?") },
            text = { Text("Everything after this message is removed from the chat, and it runs again from your edit.") },
            confirmButton = { HQAlertButton(onClick = {
                confirmEdit = null
                if (!chat.edit(id, text)) toast("This message can’t be edited.")
                composer.editingMessage = null; composer.set(drafts.read(chat.draftKey))
            }) { Text("Send and Rerun", color = LocalChatColors.current.danger) } },
            dismissButton = { HQAlertButton(onClick = { confirmEdit = null }) { Text("Cancel") } },
        )
    }
}

// ---- Open questions ------------------------------------------------------------------------------------------

@Composable
private fun DockCard(content: @Composable () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), shape = RoundedCornerShape(18.dp),
        color = LocalChatColors.current.botBubble,
    ) { Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp)) { content() } }
}

/** A clarify tool runs but its question never reached the phone (iOS `PromptRows` `.undelivered`). */
@Composable
private fun UndeliveredQuestionNote() {
    DockCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.ErrorOutline, null, tint = LocalChatColors.current.danger, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(RequestCenter.UNDELIVERED_TITLE, style = HQType.headline, color = HQColors.label)
        }
        Text(RequestCenter.UNDELIVERED, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(top = 6.dp))
    }
}

/** Run / Reject, with Allow for This Chat and Always Allow behind More… (spec 1x-questions §approval). */
@Composable
private fun ApprovalCard(a: Ask.Approval, answer: (String) -> Unit) {
    var more by remember(a.id) { mutableStateOf(false) }
    var confirmAlways by remember(a.id) { mutableStateOf(false) }
    val colors = LocalChatColors.current
    DockCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(26.dp).clip(CircleShape).background(HQColors.tint), Alignment.Center) {
                Icon(Icons.Outlined.Terminal, null, tint = Color.White, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(10.dp))
            Text("Approval needed", style = HQType.headline, color = HQColors.label)
        }
        Text("Command", style = HQType.footnote, color = colors.secondaryText, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
        Box(
            Modifier.fillMaxWidth().heightIn(max = 160.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Text(a.command, fontFamily = FontFamily.Monospace, fontSize = 15.sp, color = HQColors.label)
        }
        if (a.description.isNotBlank()) Text(a.description, style = HQType.footnote, color = colors.secondaryText, modifier = Modifier.padding(top = 8.dp))
        // "Expires within 5 min", ticking (upstream `ApprovalExpiry`).
        var nowS by remember(a.id) { mutableStateOf(System.currentTimeMillis() / 1000.0) }
        LaunchedEffect(a.id) { while (true) { kotlinx.coroutines.delay(1_000); nowS = System.currentTimeMillis() / 1000.0 } }
        val expiry = net.sitekings.hermeshq.chat.ApprovalExpiry.label(a.firstSeenMs / 1000.0, a.timeoutS.toDouble(), nowS)
        if (expiry.isNotEmpty()) Text(expiry, style = HQType.footnote, color = if (expiry == net.sitekings.hermeshq.chat.ApprovalExpiry.EXPIRED) colors.danger else colors.secondaryText, modifier = Modifier.padding(top = 6.dp))
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Reject", style = HQType.body, color = HQColors.label2,
                modifier = Modifier.clip(CircleShape).clickable { answer("deny") }.padding(horizontal = 14.dp, vertical = 10.dp),
            )
            if (a.allowSession || a.allowAlways) Box {
                Row(
                    Modifier.height(44.dp).clip(CircleShape).background(HQColors.fill).clickable { more = true }.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("More…", style = HQType.body, color = HQColors.label)
                    Icon(Icons.Rounded.ExpandMore, null, tint = HQColors.label, modifier = Modifier.size(20.dp))
                }
                net.sitekings.hermeshq.ui.kit.HQMenu(expanded = more, onDismissRequest = { more = false }) {
                    if (a.allowSession) net.sitekings.hermeshq.ui.kit.HQMenuItem("Allow for This Chat", Icons.Outlined.CheckCircle) { more = false; answer("session") }
                    if (a.allowAlways) net.sitekings.hermeshq.ui.kit.HQMenuItem("Always Allow", Icons.Outlined.VerifiedUser, destructive = true) { more = false; confirmAlways = true }
                }
            }
            Box(
                Modifier.height(44.dp).clip(CircleShape).background(HQColors.tint).clickable { answer("once") }.padding(horizontal = 22.dp),
                Alignment.Center,
            ) { Text("Run", style = HQType.headline, color = Color.White) }
        }
    }
    if (confirmAlways) HQAlertDialog(
        onDismissRequest = { confirmAlways = false },
        title = { Text("Always allow this?") },
        text = { Text("Hermes will run commands like this without asking again, in every chat.") },
        confirmButton = { HQAlertButton(onClick = { confirmAlways = false; answer("always") }) { Text("Always Allow", color = colors.danger) } },
        dismissButton = { HQAlertButton(onClick = { confirmAlways = false }) { Text("Cancel") } },
    )
}

/** One page per question; answers are locked together at the end. */
@Composable
private fun ClarifyDock(c: Ask.Clarify, rc: RequestCenter) {
    val scope = rememberCoroutineScope()
    var page by remember(c.id) { mutableStateOf(0) }
    val answers = remember(c.id) { mutableStateListOf<String?>().apply { repeat(c.questions.size) { add(null) } } }
    var picks by remember(c.id, page) { mutableStateOf(setOf<String>()) }
    var typed by remember(c.id, page) { mutableStateOf("") }
    var sending by remember(c.id) { mutableStateOf(false) }
    val q = c.questions.getOrNull(page) ?: return
    DockCard {
        if (c.questions.size > 1) Text("Question ${page + 1} of ${c.questions.size}", fontSize = 12.sp, color = LocalChatColors.current.secondaryText)
        Text(q.text, fontWeight = FontWeight.SemiBold)
        Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
            q.choices.forEach { choice ->
                val on = choice in picks
                Row(Modifier.fillMaxWidth().clickable { picks = if (q.multi) (if (on) picks - choice else picks + choice) else setOf(choice); if (!q.multi) typed = "" }, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.padding(10.dp)) { net.sitekings.hermeshq.ui.kit.HQCheckCircle(on) }
                    Text(choice, Modifier.padding(start = 2.dp))
                }
            }
        }
        net.sitekings.hermeshq.ui.kit.HQField(
            typed, { typed = it; if (!q.multi && it.isNotBlank()) picks = emptySet() }, Modifier.fillMaxWidth(),
            placeholder = { Text(if (q.choices.isEmpty()) "Your answer" else "Something else") },
        )
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val staged = rc.stagedAnswer(q, picks, typed)
            Button(enabled = staged != null && !sending, onClick = {
                answers[page] = staged
                if (page < c.questions.size - 1) page++ else {
                    sending = true
                    scope.launch { if (!rc.answerClarify(c, answers.toList())) sending = false }
                }
            }) { Text(if (page < c.questions.size - 1) "Next" else "Send") }
            TextButton(enabled = !sending, onClick = { rc.skipClarify(c) }) { Text("Skip") }
        }
    }
}

/** sudo / secret / vault prompts: a masked field; Decline sends an empty value. A login is sent as a JSON string. */
@Composable
private fun ValueSheet(v: Ask.Value, answer: (String) -> Unit) {
    var value by remember(v.id) { mutableStateOf("") }
    var identifier by remember(v.id) { mutableStateOf("") }
    DockCard {
        Text(v.title, fontWeight = FontWeight.SemiBold)
        if (v.prompt.isNotBlank()) Text(v.prompt, fontSize = 14.sp, color = LocalChatColors.current.secondaryText)
        if (v.isLogin) net.sitekings.hermeshq.ui.kit.HQField(
            identifier, { identifier = it }, Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true,
            label = { Text("Email or username") }, placeholder = { Text("you@example.com") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        )
        net.sitekings.hermeshq.ui.kit.HQField(
            value, { value = it }, Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true,
            label = if (v.isLogin) ({ Text("Password") }) else null,
            visualTransformation = if (v.isCode) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = if (v.isCode) KeyboardType.NumberPassword else KeyboardType.Password),
        )
        val ready = value.isNotEmpty() && (!v.isLogin || identifier.isNotBlank())
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = ready, onClick = {
                val out = if (v.isLogin) kotlinx.serialization.json.buildJsonObject {
                    put("identifier", kotlinx.serialization.json.JsonPrimitive(identifier.trim()))
                    put("password", kotlinx.serialization.json.JsonPrimitive(value))
                }.toString() else value
                answer(out); value = ""; identifier = ""
            }) { Text(v.primary) }
            TextButton(onClick = { answer(""); value = ""; identifier = "" }) { Text(v.decline) }
        }
    }
}
