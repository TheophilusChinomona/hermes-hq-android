package net.sitekings.hermeshq.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Light or Dark (spec 1x-settings §3.5): device-wide, not per gateway. Stored as `system|light|dark`. */
enum class ThemeMode(val raw: String, val label: String) {
    SYSTEM("system", "System"), LIGHT("light", "Light"), DARK("dark", "Dark");

    companion object {
        fun from(raw: String?): ThemeMode = entries.firstOrNull { it.raw == raw } ?: SYSTEM
    }
}

/** Chat text size: a scale on the chat's text, on top of the system font size. */
enum class ChatTextSize(val raw: String, val label: String, val scale: Float) {
    SMALL("small", "Small", 0.88f), DEFAULT("default", "Default", 1.0f), LARGE("large", "Large", 1.15f), LARGER("larger", "Larger", 1.3f);

    companion object {
        fun from(raw: String?): ChatTextSize = entries.firstOrNull { it.raw == raw } ?: DEFAULT
    }
}

/** Text Direction (spec 3x-settings §6): Auto follows each paragraph's first strong letter. Code stays left-to-right. */
enum class TextDirection(val raw: String, val label: String) {
    AUTO("auto", "Auto"), RTL("rtl", "Right to Left"), LTR("ltr", "Left to Right");

    companion object {
        fun from(raw: String?): TextDirection = entries.firstOrNull { it.raw == raw } ?: AUTO
    }
}

/** Inline Embeds (spec 3x-settings §11): Ask shows a placeholder until each service is allowed. */
enum class EmbedMode(val raw: String, val label: String) {
    ASK("ask", "Ask"), ALWAYS("always", "Always"), OFF("off", "Off");

    companion object {
        fun from(raw: String?): EmbedMode = entries.firstOrNull { it.raw == raw } ?: ASK
    }
}

/** Settings › Chat › Tool Calls › Tool Call Style (upstream `ToolCallStyle`); At the Bottom is the default. */
enum class ToolCallStyle(val raw: String, val label: String, val detail: String) {
    ROWS("rows", "Rows", "Each run of steps is a quiet line you tap to open."),
    LINE("line", "One Line", "A reply’s steps fold into one line above its words, such as “Worked for 42s\u00A0· 5\u00A0steps”."),
    BOTTOM("bottom", "At the Bottom", "While the bot works, the line under the typing dots names each step as it runs. Then they fold into one line."),
    BUBBLES("bubbles", "Bubbles", "Each step in its own bubble, commands in a code block, as Hermes posts them in Telegram."),
    HEADER("header", "In Header", "Steps stay out of the chat. The line under the bot’s name shows the step it’s on.");

    companion object {
        fun from(raw: String?): ToolCallStyle = entries.firstOrNull { it.raw == raw } ?: BOTTOM
    }
}

/** Tool Calls After Reply: Keep or Hide the steps once a reply is done. */
enum class ToolCallsAfterReply(val raw: String, val label: String) {
    KEEP("keep", "Keep"), HIDE("hide", "Hide");

    companion object {
        fun from(raw: String?): ToolCallsAfterReply = entries.firstOrNull { it.raw == raw } ?: KEEP
    }
}

/** File Changes: how the "N files changed" card under a reply is drawn. */
enum class FileChangesLook(val raw: String, val label: String) {
    OFF("off", "Off"), FOLDED("folded", "Folded"), OPEN("open", "Open");

    companion object {
        fun from(raw: String?): FileChangesLook = entries.firstOrNull { it.raw == raw } ?: FOLDED
    }
}

/** Power Saver: Auto follows the phone's Battery Saver; On and Off override it (decorative motion only). */
enum class PowerSaverMode(val raw: String, val label: String) {
    AUTO("auto", "Automatic"), ON("on", "On"), OFF("off", "Off");

    companion object {
        fun from(raw: String?): PowerSaverMode = entries.firstOrNull { it.raw == raw } ?: AUTO
    }
}

/**
 * Completion Sound variants: the upstream presets (`App/Audio/CompletionSounds.swift`) made only of plain tones, with
 * their ids, so a choice means the same sound on every device. 1 is the web's default.
 */
enum class CompletionSoundVariant(val id: Int, val label: String) {
    COMFORT(1, "Two-Note Comfort"), TRI_TONE(4, "Tri-Tone Message"), ONLINE(7, "Systems Online"), CHIMES(10, "Wind Chimes");

    companion object {
        fun from(id: Int): CompletionSoundVariant = entries.firstOrNull { it.id == id } ?: COMFORT
    }
}

/**
 * This phone's own preferences (not the gateway's), as StateFlows over SharedPreferences. One instance per process:
 * use [AppPrefs.get].
 */
class AppPrefs private constructor(private val prefs: SharedPreferences) {
    private val _themeMode = MutableStateFlow(ThemeMode.from(prefs.getString(KEY_THEME, null)))
    /** Read this in HermesTheme: SYSTEM follows the phone. */
    val themeMode: StateFlow<ThemeMode> = _themeMode

    private val _chatTextSize = MutableStateFlow(ChatTextSize.from(prefs.getString(KEY_TEXT_SIZE, null)))
    /** Multiply chat text sizes by `chatTextSize.value.scale`. */
    val chatTextSize: StateFlow<ChatTextSize> = _chatTextSize

    private val _sendOnEnter = MutableStateFlow(prefs.getBoolean(KEY_SEND_ON_ENTER, false))
    /** When on, the composer's Enter key sends; when off it adds a new line. Off by default (a phone keyboard). */
    val sendOnEnter: StateFlow<Boolean> = _sendOnEnter

    private fun bool(key: String, default: Boolean) = MutableStateFlow(prefs.getBoolean(key, default))
    private fun putBool(flow: MutableStateFlow<Boolean>, key: String, on: Boolean) {
        flow.value = on
        prefs.edit().putBoolean(key, on).apply()
    }

    private val _haptics = bool(KEY_HAPTICS, true)
    /** Settings › Sounds & Haptics › Haptics. Every tap the app plays goes through `settings.Haptics`, which reads this. */
    val haptics: StateFlow<Boolean> = _haptics
    fun setHaptics(on: Boolean) = putBool(_haptics, KEY_HAPTICS, on)

    private val _completionSound = bool(KEY_COMPLETION_SOUND, true)
    /** Plays when a bot’s reply finishes (spec 1x-settings §3.7). Chat: play once per session per 2 s while in front. */
    val completionSound: StateFlow<Boolean> = _completionSound
    fun setCompletionSound(on: Boolean) = putBool(_completionSound, KEY_COMPLETION_SOUND, on)

    private val _completionSoundVariant = MutableStateFlow(CompletionSoundVariant.from(prefs.getInt(KEY_COMPLETION_VARIANT, 1)))
    val completionSoundVariant: StateFlow<CompletionSoundVariant> = _completionSoundVariant
    fun setCompletionSoundVariant(v: CompletionSoundVariant) {
        _completionSoundVariant.value = v
        prefs.edit().putInt(KEY_COMPLETION_VARIANT, v.id).apply()
    }

    private val _powerSaver = MutableStateFlow(PowerSaverMode.from(prefs.getString(KEY_POWER_SAVER, null)))
    val powerSaver: StateFlow<PowerSaverMode> = _powerSaver
    fun setPowerSaver(mode: PowerSaverMode) {
        _powerSaver.value = mode
        prefs.edit().putString(KEY_POWER_SAVER, mode.raw).apply()
    }

    /**
     * Chat rendering: true while decorative loops (shimmer, pulse, idle heads, hearts) should stand still — Power Saver
     * On, or Automatic while the phone's Battery Saver is on. Status motion (a working arc, a speaking head) keeps going.
     */
    fun decorativeStill(context: Context): Boolean = when (_powerSaver.value) {
        PowerSaverMode.ON -> true
        PowerSaverMode.OFF -> false
        PowerSaverMode.AUTO -> (context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)?.isPowerSaveMode == true
    }

    private val _attachmentLimitMb = MutableStateFlow(clampAttachment(prefs.getInt(KEY_ATTACHMENT_MB, ATTACHMENT_DEFAULT_MB)))
    /** Largest Attachment (spec 3x-settings §4), 1…32 MB, default 32. */
    val attachmentLimitMb: StateFlow<Int> = _attachmentLimitMb
    /** Chat attachments: the largest file sent or previewed inline, in bytes. */
    val attachmentLimitBytes: Long get() = _attachmentLimitMb.value * 1024L * 1024L
    fun setAttachmentLimitMb(mb: Int) {
        val v = clampAttachment(mb)
        _attachmentLimitMb.value = v
        prefs.edit().putInt(KEY_ATTACHMENT_MB, v).apply()
    }

    private val _textDirection = MutableStateFlow(TextDirection.from(prefs.getString(KEY_TEXT_DIRECTION, null)))
    /** Chat rendering: prose paragraphs' base direction (code always left-to-right). */
    val textDirection: StateFlow<TextDirection> = _textDirection
    fun setTextDirection(d: TextDirection) {
        _textDirection.value = d
        prefs.edit().putString(KEY_TEXT_DIRECTION, d.raw).apply()
    }

    private val _reactions = bool(KEY_REACTIONS, false)
    /** Chat rendering: Message Reactions on (the hold menu offers React). Chips show whatever this says. */
    val messageReactions: StateFlow<Boolean> = _reactions
    fun setMessageReactions(on: Boolean) {
        putBool(_reactions, KEY_REACTIONS, on)
        prefs.edit().putBoolean(KEY_REACTIONS_TOUCHED, true).apply()
    }
    val messageReactionsTouched: Boolean get() = prefs.getBoolean(KEY_REACTIONS_TOUCHED, false)

    private val _vibeHearts = bool(KEY_VIBE_HEARTS, true)
    /** Chat rendering: Vibe Hearts float up when a reply says something warm. */
    val vibeHearts: StateFlow<Boolean> = _vibeHearts
    fun setVibeHearts(on: Boolean) = putBool(_vibeHearts, KEY_VIBE_HEARTS, on)

    private val _introSplash = bool(KEY_INTRO_SPLASH, true)
    /** Chat rendering: Greeting on Empty Chats (the web's Intro Splash). */
    val introSplash: StateFlow<Boolean> = _introSplash
    fun setIntroSplash(on: Boolean) = putBool(_introSplash, KEY_INTRO_SPLASH, on)

    private val _embedMode = MutableStateFlow(EmbedMode.from(prefs.getString(KEY_EMBED_MODE, null)))
    /** Chat rendering: Inline Embeds for a link alone in its paragraph. */
    val inlineEmbeds: StateFlow<EmbedMode> = _embedMode
    fun setInlineEmbeds(mode: EmbedMode) {
        _embedMode.value = mode
        prefs.edit().putString(KEY_EMBED_MODE, mode.raw).apply()
    }

    private val _embedAllowed = MutableStateFlow(prefs.getStringSet(KEY_EMBED_ALLOWED, emptySet())!!.toSet())
    /** Chat rendering: providers allowed under Ask ("youtube", "x", …). */
    val embedAllowed: StateFlow<Set<String>> = _embedAllowed
    fun allowEmbed(provider: String) {
        val next = _embedAllowed.value + provider
        _embedAllowed.value = next
        prefs.edit().putStringSet(KEY_EMBED_ALLOWED, next).apply()
    }
    fun resetEmbedAllowed() {
        _embedAllowed.value = emptySet()
        prefs.edit().remove(KEY_EMBED_ALLOWED).apply()
    }

    private val _fileBrowser = bool(KEY_FILE_BROWSER, false)
    /** Chat rendering: Files Button in Chats (a Files button in the bar of chats with a project folder). */
    val fileBrowser: StateFlow<Boolean> = _fileBrowser
    fun setFileBrowser(on: Boolean) = putBool(_fileBrowser, KEY_FILE_BROWSER, on)

    private val _toolCallStyle = MutableStateFlow(ToolCallStyle.from(prefs.getString(KEY_TOOL_STYLE, null)))
    /** Chat rendering: Tool Call Style. */
    val toolCallStyle: StateFlow<ToolCallStyle> = _toolCallStyle
    fun setToolCallStyle(style: ToolCallStyle) {
        _toolCallStyle.value = style
        prefs.edit().putString(KEY_TOOL_STYLE, style.raw).apply()
    }

    private val _toolCallsAfterReply = MutableStateFlow(ToolCallsAfterReply.from(prefs.getString(KEY_TOOL_AFTER, null)))
    /** Chat rendering: keep or hide a reply's steps once it is done. */
    val toolCallsAfterReply: StateFlow<ToolCallsAfterReply> = _toolCallsAfterReply
    fun setToolCallsAfterReply(v: ToolCallsAfterReply) {
        _toolCallsAfterReply.value = v
        prefs.edit().putString(KEY_TOOL_AFTER, v.raw).apply()
    }

    private val _fileChanges = MutableStateFlow(FileChangesLook.from(prefs.getString(KEY_FILE_CHANGES, null)))
    /** Chat rendering: the "N files changed" card under a reply. */
    val fileChanges: StateFlow<FileChangesLook> = _fileChanges
    fun setFileChanges(v: FileChangesLook) {
        _fileChanges.value = v
        prefs.edit().putString(KEY_FILE_CHANGES, v.raw).apply()
    }

    private val _inAppTips = bool(KEY_TIPS, true)
    val inAppTips: StateFlow<Boolean> = _inAppTips
    fun setInAppTips(on: Boolean) = putBool(_inAppTips, KEY_TIPS, on)

    private val _sessionStrip = bool(KEY_SESSION_STRIP, true)
    /** Chat rendering: Other Chats at the Top (the strip of the bot's other chats). */
    val sessionStrip: StateFlow<Boolean> = _sessionStrip
    fun setSessionStrip(on: Boolean) = putBool(_sessionStrip, KEY_SESSION_STRIP, on)

    private val _newChatAsksProject = bool(KEY_NEW_CHAT_PROJECT, true)
    val newChatAsksProject: StateFlow<Boolean> = _newChatAsksProject
    fun setNewChatAsksProject(on: Boolean) = putBool(_newChatAsksProject, KEY_NEW_CHAT_PROJECT, on)

    /**
     * Default Project Folder (spec 3x-settings §5): per account and profile, kept on this phone. New chats send
     * `cwd` + `cwd_explicit: true` when one is set.
     */
    fun defaultProjectFolder(account: String, profile: String): String? =
        (prefs.getString(folderKey(account, profile), null) ?: prefs.getString(legacyFolderKey(account, profile), null))?.takeIf { it.isNotBlank() }

    fun setDefaultProjectFolder(account: String, profile: String, path: String?) {
        val e = prefs.edit()
        e.remove(legacyFolderKey(account, profile))
        if (path.isNullOrBlank()) e.remove(folderKey(account, profile)) else e.putString(folderKey(account, profile), path.trim())
        e.apply()
        _foldersChanged.value = _foldersChanged.value + 1
    }
    private val _foldersChanged = MutableStateFlow(0)
    val foldersChanged: StateFlow<Int> = _foldersChanged
    /** The iPhone's own key, so the folder travels with the other synced settings (`SyncedSettings.account`). */
    private fun folderKey(account: String, profile: String) = "hqn.defaultProjectFolder.$account.${profile.ifEmpty { "default" }}"
    /** Where 0.4.25 and earlier kept it (read once more, then replaced on the next save). */
    private fun legacyFolderKey(account: String, profile: String) = "hq.defaultFolder." + (account + "|" + profile).hashCode().toUInt().toString(16)

    /**
     * Chat Font (spec 3x-settings §8): the family each bot's config names (`desktop.font_family`), as Settings last
     * read or saved it. Chat rendering: `chatFontFamily(profile)`; empty means the system font.
     */
    fun chatFontFamily(profile: String): String = prefs.getString("hq.chatFont." + profile, "") ?: ""
    fun rememberChatFont(profile: String, family: String) {
        prefs.edit().putString("hq.chatFont." + profile, family).apply()
        _chatFontChanged.value = _chatFontChanged.value + 1
    }
    private val _chatFontChanged = MutableStateFlow(0)
    val chatFontChanged: StateFlow<Int> = _chatFontChanged

    /** My Style for Edit Head (spec 1x-settings §7.4): a stored head record as JSON, per phone. */
    var headStyle: String?
        get() = prefs.getString(KEY_HEAD_STYLE, null)
        set(value) { prefs.edit().apply { if (value == null) remove(KEY_HEAD_STYLE) else putString(KEY_HEAD_STYLE, value) }.apply() }

    /** Settings › Plugin Updates › Check Automatically, per gateway account (upstream `plugins.updateCheck.autoOff`). */
    fun pluginAutoCheck(account: String): Boolean = !prefs.getBoolean("hq.plugins.autoOff." + account.hashCode().toUInt().toString(16), false)
    fun setPluginAutoCheck(account: String, on: Boolean) {
        prefs.edit().putBoolean("hq.plugins.autoOff." + account.hashCode().toUInt().toString(16), !on).apply()
    }

    private fun accountKey(prefix: String, account: String) = prefix + account.hashCode().toUInt().toString(16)

    /** Reopen Last Chat on Launch, as last read from the gateway (upstream `launchChat.resume.<account>`, default on). */
    fun resumeLastChat(account: String): Boolean = prefs.getBoolean(accountKey("hq.launchChat.resume.", account), true)
    fun setResumeLastChat(account: String, on: Boolean) { prefs.edit().putBoolean(accountKey("hq.launchChat.resume.", account), on).apply() }

    /** The chat on show when the app last left the foreground (upstream `launchChat.chat.<account>`), as LaunchChat's line. */
    fun lastChat(account: String): String? = prefs.getString(accountKey("hq.launchChat.chat.", account), null)
    fun setLastChat(account: String, line: String?, foreground: Boolean = true) {
        prefs.edit().apply {
            if (line == null) remove(accountKey("hq.launchChat.chat.", account)) else putString(accountKey("hq.launchChat.chat.", account), line)
            // [restore] While HQ is in front a chat on show also sets the "on screen" marker, which a trip to the background clears.
            if (line != null && foreground) putString(LAUNCH_ON_SCREEN, accountKey("", account)) else remove(LAUNCH_ON_SCREEN)
        }.apply()
    }

    /** [restore] Back in front with [account]'s chat still on show: the marker is set again. */
    fun launchCameToFront(account: String?) {
        if (account != null && lastChat(account) != null) prefs.edit().putString(LAUNCH_ON_SCREEN, accountKey("", account)).apply()
    }

    /** [restore] HQ left the foreground cleanly: no chat of this run counts as crashed any more. */
    fun launchWentToBackground() { if (prefs.contains(LAUNCH_ON_SCREEN)) prefs.edit().remove(LAUNCH_ON_SCREEN).apply() }

    /**
     * [restore] First thing at a cold launch: a marker still set means the run before ended (a crash, or killed in front)
     * with that account's chat on screen. Its remembered chat is dropped (it may crash again on the same data) and the
     * marker cleared. True when it was [account]'s.
     */
    fun takeLaunchCrash(account: String): Boolean {
        val marked = prefs.getString(LAUNCH_ON_SCREEN, null) ?: return false
        prefs.edit().apply {
            remove(LAUNCH_ON_SCREEN)
            remove("hq.launchChat.chat.$marked")
        }.commit()
        return marked == accountKey("", account)
    }

    private val _tabOrder = MutableStateFlow(0)
    /** Bumps when any account's tab order changes, so the tab bar re-reads it. */
    val tabOrderChanged: StateFlow<Int> = _tabOrder
    /** Settings › Appearance › Tabs (upstream `hqn.tabOrder.<account>`): the stored keys, or null for the default. */
    fun tabOrder(account: String): List<String>? =
        prefs.getString(accountKey("hq.tabOrder.", account), null)?.split(',')?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }
    fun setTabOrder(account: String, keys: List<String>?) {
        prefs.edit().apply { if (keys == null) remove(accountKey("hq.tabOrder.", account)) else putString(accountKey("hq.tabOrder.", account), keys.joinToString(",")) }.apply()
        _tabOrder.value++
    }

    private val _updateFeedOverride = MutableStateFlow(prefs.getString(KEY_UPDATE_FEED, "") ?: "")
    /** Settings › About › Updates › Update Address: the owner's feed URL; empty uses the build's own. */
    val updateFeedOverride: StateFlow<String> = _updateFeedOverride
    fun setUpdateFeedOverride(url: String) {
        val clean = url.trim()
        _updateFeedOverride.value = clean
        prefs.edit().apply { if (clean.isEmpty()) remove(KEY_UPDATE_FEED) else putString(KEY_UPDATE_FEED, clean) }.apply()
    }

    /** When the update feed was last read (quiet checks run at most once per 12 h). */
    var updateLastCheck: Long
        get() = prefs.getLong(KEY_UPDATE_LAST_CHECK, 0L)
        set(value) { prefs.edit().putLong(KEY_UPDATE_LAST_CHECK, value).apply() }

    /** The last feed that offered a newer version, with the address it came from, so the badge survives a restart. */
    var updateLastOffer: Pair<String, String>?
        get() {
            val feed = prefs.getString(KEY_UPDATE_OFFER_FEED, null) ?: return null
            val json = prefs.getString(KEY_UPDATE_OFFER_JSON, null) ?: return null
            return feed to json
        }
        set(value) {
            prefs.edit().apply {
                if (value == null) { remove(KEY_UPDATE_OFFER_FEED); remove(KEY_UPDATE_OFFER_JSON) }
                else { putString(KEY_UPDATE_OFFER_FEED, value.first); putString(KEY_UPDATE_OFFER_JSON, value.second) }
            }.apply()
        }

    /** Back & Reset › Reset App Settings: every preference here back to its default. The update address stays. */
    fun resetAll() {
        val feed = _updateFeedOverride.value
        prefs.edit().clear().apply { if (feed.isNotEmpty()) putString(KEY_UPDATE_FEED, feed) }.apply()
        _themeMode.value = ThemeMode.SYSTEM; _chatTextSize.value = ChatTextSize.DEFAULT; _sendOnEnter.value = false
        _haptics.value = true; _completionSound.value = true; _completionSoundVariant.value = CompletionSoundVariant.COMFORT
        _powerSaver.value = PowerSaverMode.AUTO; _attachmentLimitMb.value = ATTACHMENT_DEFAULT_MB; _textDirection.value = TextDirection.AUTO
        _reactions.value = false; _vibeHearts.value = true; _introSplash.value = true; _embedMode.value = EmbedMode.ASK
        _embedAllowed.value = emptySet(); _fileBrowser.value = false; _toolCallStyle.value = ToolCallStyle.BOTTOM
        _toolCallsAfterReply.value = ToolCallsAfterReply.KEEP; _fileChanges.value = FileChangesLook.FOLDED; _inAppTips.value = true
        _sessionStrip.value = true; _newChatAsksProject.value = true; _tabOrder.value++
        _foldersChanged.value = _foldersChanged.value + 1; _chatFontChanged.value = _chatFontChanged.value + 1
        AppearancePrefs.existing?.reload()
    }

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        prefs.edit().putString(KEY_THEME, mode.raw).apply()
    }

    fun setChatTextSize(size: ChatTextSize) {
        _chatTextSize.value = size
        prefs.edit().putString(KEY_TEXT_SIZE, size.raw).apply()
    }

    fun setSendOnEnter(on: Boolean) {
        _sendOnEnter.value = on
        prefs.edit().putBoolean(KEY_SEND_ON_ENTER, on).apply()
    }

    /** [sync] Settings from another device were written underneath: the synced ones are read again. */
    internal fun reloadSynced() {
        _themeMode.value = ThemeMode.from(prefs.getString(KEY_THEME, null))
        _completionSound.value = prefs.getBoolean(KEY_COMPLETION_SOUND, true)
        _completionSoundVariant.value = CompletionSoundVariant.from(prefs.getInt(KEY_COMPLETION_VARIANT, 1))
        _attachmentLimitMb.value = clampAttachment(prefs.getInt(KEY_ATTACHMENT_MB, ATTACHMENT_DEFAULT_MB))
        _reactions.value = prefs.getBoolean(KEY_REACTIONS, false)
        _introSplash.value = prefs.getBoolean(KEY_INTRO_SPLASH, true)
        _fileBrowser.value = prefs.getBoolean(KEY_FILE_BROWSER, false)
        _toolCallStyle.value = ToolCallStyle.from(prefs.getString(KEY_TOOL_STYLE, null))
        _toolCallsAfterReply.value = ToolCallsAfterReply.from(prefs.getString(KEY_TOOL_AFTER, null))
        _fileChanges.value = FileChangesLook.from(prefs.getString(KEY_FILE_CHANGES, null))
        _inAppTips.value = prefs.getBoolean(KEY_TIPS, true)
        _newChatAsksProject.value = prefs.getBoolean(KEY_NEW_CHAT_PROJECT, true)
        _foldersChanged.value = _foldersChanged.value + 1
    }

    companion object {
        private const val FILE = "hq_app_prefs"
        const val KEY_THEME = "hq.appearance"
        const val KEY_TEXT_SIZE = "hq.chatTextSize"
        const val KEY_SEND_ON_ENTER = "hq.sendOnEnter"
        const val KEY_HAPTICS = "hq.haptics"
        const val KEY_COMPLETION_SOUND = "hq.completionSoundOn"
        const val KEY_COMPLETION_VARIANT = "hq.completionSoundVariant"
        const val KEY_POWER_SAVER = "hq.powerSaver"
        const val KEY_ATTACHMENT_MB = "hq.attachmentLimitMb"
        const val KEY_TEXT_DIRECTION = "hq.textDirection"
        const val KEY_REACTIONS = "hq.reactions"
        const val KEY_REACTIONS_TOUCHED = "hq.reactions.touched"
        const val KEY_VIBE_HEARTS = "hq.vibeHearts"
        const val KEY_INTRO_SPLASH = "hq.introSplash"
        const val KEY_EMBED_MODE = "hq.embedMode"
        const val KEY_EMBED_ALLOWED = "hq.embedAllowed"
        const val KEY_FILE_BROWSER = "hq.fileBrowser"
        const val KEY_TOOL_STYLE = "hq.chat.toolCallStyle"
        const val KEY_TOOL_AFTER = "hq.chat.toolCallsAfterReply"
        const val KEY_FILE_CHANGES = "hq.chat.fileChanges"
        const val KEY_TIPS = "hq.inAppTips"
        const val KEY_SESSION_STRIP = "hq.sessionStrip"
        const val KEY_NEW_CHAT_PROJECT = "hq.newChatAsksProject"
        const val KEY_HEAD_STYLE = "hq.head.style"
        const val KEY_UPDATE_FEED = "hq.update.feed"
        const val KEY_UPDATE_LAST_CHECK = "hq.update.lastCheck"
        const val KEY_UPDATE_OFFER_FEED = "hq.update.offer.feed"
        const val KEY_UPDATE_OFFER_JSON = "hq.update.offer.json"
        const val ATTACHMENT_DEFAULT_MB = 32
        val ATTACHMENT_RANGE = 1..32

        fun clampAttachment(mb: Int): Int = mb.coerceIn(ATTACHMENT_RANGE)

        @Volatile private var instance: AppPrefs? = null

        private const val LAUNCH_ON_SCREEN = "hq.launchChat.onScreen"
        fun get(context: Context): AppPrefs = instance ?: synchronized(this) {
            instance ?: AppPrefs(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)).also { instance = it }
        }
    }
}
