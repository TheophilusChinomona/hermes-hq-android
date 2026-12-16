package net.sitekings.hermeshq.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Appearance › Chats › Chat Bubbles › Style (upstream `BubbleStyle`): how messages are filled. Solid unless another
 * was picked. Glass is a frosted fill on Android (there is no Liquid Glass).
 */
enum class BubbleStyle(val raw: String, val label: String, val line: String) {
    SOLID("solid", "Solid", "Solid: filled with your theme’s colors."),
    GLASS("glass", "Glass", "Glass: frosted glass in your theme’s colors."),
    TINTED("tinted", "Tinted", "Tinted: the colors of your Chat Background."),
    CARD("card", "Card", "Card: replies are soft cards. Your messages are Tinted.");

    companion object {
        fun from(raw: String?): BubbleStyle = entries.firstOrNull { it.raw == raw } ?: SOLID
    }
}

/** The nine named message colours (upstream `MessageColour.Preset`): each deep enough for white words, light and dark. */
enum class MessageColourPreset(val raw: String, val label: String, val light: Long, val dark: Long) {
    BLUE("blue", "Blue", 0xFF126FD4, 0xFF116DD2),
    INDIGO("indigo", "Indigo", 0xFF5856D6, 0xFF625BBF),
    PURPLE("purple", "Purple", 0xFF9A45D6, 0xFF8A49B8),
    PINK("pink", "Pink", 0xFFCE3F71, 0xFFAF3A62),
    RED("red", "Red", 0xFFD9342B, 0xFFB5392D),
    ORANGE("orange", "Orange", 0xFFBF5509, 0xFFA54B0A),
    GREEN("green", "Green", 0xFF1D883C, 0xFF257538),
    TEAL("teal", "Teal", 0xFF0D8282, 0xFF1E7272),
    /** The page's own grey. */
    GRAPHITE("graphite", "Graphite", 0xFF6E6E73, 0xFF48484A);

    fun argb(dark: Boolean): Long = if (dark) this.dark else light

    companion object {
        fun from(raw: String?): MessageColourPreset? = entries.firstOrNull { it.raw == raw }
    }
}

/**
 * The colour of your own messages (upstream `MessageColour`): the theme's, each bot's face, a named one or any other.
 * Stored as nothing, `botFace`, the name, or `#RRGGBB`.
 */
sealed class MessageColour {
    data object Theme : MessageColour()
    /** Each bot's chat in the colour of its face; the theme's where there is no one bot. */
    data object BotFace : MessageColour()
    data class Preset(val preset: MessageColourPreset) : MessageColour()
    data class Custom(val rgb: Int) : MessageColour()
    /** A bot face's own colour (never stored: a bot's pick stores "face", and the face gives this). */
    data class Face(val argb: Long) : MessageColour()

    val stored: String?
        get() = when (this) {
            Theme -> null
            BotFace -> "botFace"
            is Preset -> preset.raw
            is Custom -> hex(rgb)
            is Face -> hex((argb and 0xFFFFFF).toInt())
        }

    val title: String
        get() = when (this) {
            Theme -> "Theme"
            BotFace -> "Bot’s Face"
            is Preset -> preset.label
            is Custom, is Face -> "Custom"
        }

    /** The bubble's ARGB in light or dark; null for the theme's own (and Bot's Face, which a chat resolves). */
    fun argb(dark: Boolean): Long? = when (this) {
        Theme, BotFace -> null
        is Preset -> preset.argb(dark)
        is Custom -> 0xFF000000L or (rgb.toLong() and 0xFFFFFF)
        is Face -> argb
    }

    companion object {
        fun hex(rgb: Int): String = "#%06X".format(rgb and 0xFFFFFF)

        /** A stored value that is not a known name or a six-digit `#RRGGBB` is the theme's own. */
        fun from(stored: String?): MessageColour {
            val text = stored ?: return Theme
            if (text == "botFace") return BotFace
            MessageColourPreset.from(text)?.let { return Preset(it) }
            parseHex(text)?.let { return Custom(it) }
            return Theme
        }

        fun parseHex(text: String?): Int? {
            val t = text?.trim() ?: return null
            if (t.length != 7 || !t.startsWith("#") || !t.drop(1).all { it in "0123456789abcdefABCDEF" }) return null
            return t.drop(1).toInt(16)
        }
    }
}

/**
 * A bot's own message colour (upstream `BotMessageColour`, Bot Info › Settings › Colour): what Chat Bubbles says (the
 * default), the bot's face, or a colour. Your messages take it in that bot's chat. Kept per gateway account and bot.
 */
object BotMessageColour {
    sealed class Choice {
        data object App : Choice()
        data object Face : Choice()
        data class Colour(val colour: MessageColour) : Choice()

        val stored: String?
            get() = when (this) {
                App -> null
                Face -> "face"
                is Colour -> colour.stored
            }

        companion object {
            /** Anything but "face", a known name or `#RRGGBB` is what Chat Bubbles says. */
            fun from(stored: String?): Choice {
                val text = stored ?: return App
                if (text == "face") return Face
                return when (val c = MessageColour.from(text)) {
                    is MessageColour.Preset, is MessageColour.Custom, is MessageColour.Face -> Colour(c)
                    else -> App
                }
            }
        }
    }

    /** The iPhone's own key, so a bot's colour travels with the other synced settings (`SyncedSettings.account`). */
    fun key(account: String, profile: String): String = "hqn.botMessageColour.$account." + profile.ifEmpty { "default" }

    /** Where 0.4.25 and earlier kept it. */
    fun legacyKey(account: String, profile: String): String =
        "hqn.botMessageColour." + account.hashCode().toUInt().toString(16) + "." + profile.ifEmpty { "default" }

    /** The colour a bot's chat paints your messages with over the app's own; null for none. */
    fun effective(app: MessageColour, bot: Choice, face: MessageColour?): MessageColour? = when (bot) {
        is Choice.Colour -> bot.colour
        Choice.Face -> face
        Choice.App -> if (app == MessageColour.BotFace) face else null
    }
}

/** Appearance › Chats › Thinking Bar (upstream `ThinkingDrive`): the Thinking slider's look and feel. */
enum class ThinkingDrive(val raw: String, val label: String, val detail: String) {
    LIGHTSPEED("lightspeed", "Lightspeed", "Stars stream through the bar, faster as it rises."),
    AFTERBURNER("afterburner", "Afterburner", "The bar is an engine’s plume, hotter as it rises."),
    CALM("calm", "Calm", "A plain bar and a tick at each level.");

    companion object {
        fun from(raw: String?): ThinkingDrive = entries.firstOrNull { it.raw == raw } ?: LIGHTSPEED
    }
}

/** Settings › Chat › Message Bar (upstream `ComposerStyle`): one row, or the two-row bar with Commands and Model. */
enum class ComposerStyle(val raw: String, val label: String) {
    COMPACT("compact", "Compact"), CLASSIC("classic", "Classic");

    companion object {
        const val NOTE = "Compact uses a single-row message pill and moves Model and Commands into +. Classic keeps the two-row bar."
        fun from(raw: String?): ComposerStyle = entries.firstOrNull { it.raw == raw } ?: COMPACT
    }
}

/** Settings › Chat › Open Links In (upstream `LinkBrowserChoice`): a Custom Tab in the app, or the default browser. */
enum class LinkBrowser(val raw: String, val label: String) {
    IN_APP("app", "In the App"), SYSTEM("default", "Default Browser");

    companion object {
        fun from(raw: String?): LinkBrowser = entries.firstOrNull { it.raw == raw } ?: IN_APP
    }
}

/** Settings › Chat › Swipe Left in a Bot's Chat (upstream `ChatSwipeLeft`). Android has no Watch Browser. */
enum class ChatSwipeLeft(val raw: String, val label: String, val subtitle: String) {
    CHATS("chats", "Chats", "This bot’s chats and projects"),
    SIDE_QUESTION("sideQuestion", "Side Question", "Ask a side question without interrupting"),
    THREADS("threads", "Threads", "This chat's threads"),
    OFF("off", "Off", "Turn off the edge swipe and tab");

    companion object {
        fun from(raw: String?): ChatSwipeLeft = entries.firstOrNull { it.raw == raw } ?: CHATS
    }
}

/**
 * Settings › Chat › Send While Replying (upstream `SendWhileBusy`): what a normal send does while a reply runs. Auto
 * and Steer both join the running reply on Android (Hermes's helper hand-off has no Android path yet).
 */
enum class SendWhileBusy(val raw: String, val label: String, val detail: String) {
    AUTO("auto", "Auto (recommended)", "Hermes can give longer tasks to a helper while you keep chatting."),
    STEER("steer", "Steer", "Add a detail or correction to guide the current reply."),
    QUEUE("queue", "Queue", "Send your message separately after the current reply finishes.");

    companion object {
        const val NOTE = "Touch and hold Send to choose a different option for one message."
        fun from(raw: String?): SendWhileBusy = entries.firstOrNull { it.raw == raw } ?: AUTO
    }
}

/** A code-drawn background (upstream `BackdropPreset`): the classic washes and the solids, each in Light and Dark. */
enum class BackdropPreset(val raw: String, val label: String, val solid: Boolean = false, val illustrated: Boolean = false) {
    AURORA("aurora", "Aurora"), SUNSET("sunset", "Sunset"), OCEAN("ocean", "Ocean"), MEADOW("meadow", "Meadow"),
    BLOSSOM("blossom", "Blossom"), DUNES("dunes", "Dunes"), NEBULA("nebula", "Nebula"),
    STONE("solidStone", "Stone", true), GRAPHITE("solidGraphite", "Graphite", true), SLATE("solidSlate", "Slate", true),
    COBALT("solidCobalt", "Cobalt", true), SPRUCE("solidSpruce", "Spruce", true), SAGE("solidSage", "Sage", true),
    SAND("solidSand", "Sand", true), TERRACOTTA("solidTerracotta", "Terracotta", true), ROSEWOOD("solidRosewood", "Rosewood", true),
    PLUM("solidPlum", "Plum", true),
    LAKE("posterLake", "Emerald Lake", illustrated = true), VILLAGE("snowyVillage", "Snowy Village", illustrated = true),
    CITY("cityDusk", "City at Dusk", illustrated = true), HILLS("rollingHills", "Rolling Hills", illustrated = true);

    companion object {
        fun from(raw: String?): BackdropPreset? = entries.firstOrNull { it.raw == raw }
    }
}

/** What a background draws: one of the app's pictures, a colour, or a photo of the person's own (its file name). */
sealed class BackdropSource {
    data class Preset(val preset: BackdropPreset) : BackdropSource()
    data class Colour(val rgb: Int) : BackdropSource()
    data class Photo(val file: String) : BackdropSource()

    val title: String get() = when (this) { is Preset -> preset.label; is Colour -> "Color"; is Photo -> "Photo" }
    val isSolid: Boolean get() = this is Colour || (this is Preset && preset.solid)
}

/** One place's background: App (behind the app's pages) or Chats. Dim is 0…80 %. */
data class Backdrop(val source: BackdropSource?, val dim: Int, val blur: Boolean, val sameAsApp: Boolean = false) {
    companion object {
        val DIM_RANGE = 0..80
        fun defaultDim(app: Boolean) = if (app) 45 else 30
    }
}

enum class WallpaperCards(val label: String) { OFF("Off"), TINTED("Tinted"), GLASS("Glass"), SOLID("Solid") }

/**
 * This phone's chat look and chat behaviour (upstream `ThemeStore`'s bubble keys, `Backdrop`, `ThinkingDrive`,
 * `ComposerStyle`, `LinkBrowserChoice`, `ChatSwipeLeft`, `SendWhileBusy`, `CameraPreferences`, `BotMessageColour`), under
 * upstream's own `hqn.*` key names. One instance per process: use [get].
 */
class ChatLookPrefs internal constructor(private val prefs: SharedPreferences, private val files: File) {
    private fun str(key: String) = prefs.getString(key, null)

    private val _cards = MutableStateFlow(WallpaperCards.entries.firstOrNull { it.name == str("app.cards") } ?: WallpaperCards.SOLID)
    val cards: StateFlow<WallpaperCards> = _cards
    fun setCards(mode: WallpaperCards) {
        prefs.edit().putString("app.cards", mode.name).apply()
        _cards.value = mode
    }
    private fun put(key: String, value: String?) = prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()

    private val _bubbleCorners = MutableStateFlow(clampCorners(prefs.getInt(KEY_BUBBLE_CORNERS, DEFAULT_CORNERS)))
    /** Chat Bubbles › Corners, 0…24 dp, 18 standard. */
    val bubbleCorners: StateFlow<Int> = _bubbleCorners
    fun setBubbleCorners(dp: Int) {
        val v = clampCorners(dp)
        _bubbleCorners.value = v
        prefs.edit().apply { if (v == DEFAULT_CORNERS) remove(KEY_BUBBLE_CORNERS) else putInt(KEY_BUBBLE_CORNERS, v) }.apply()
    }

    private val _bubbleStyle = MutableStateFlow(BubbleStyle.from(str(KEY_BUBBLE_STYLE)))
    val bubbleStyle: StateFlow<BubbleStyle> = _bubbleStyle
    fun setBubbleStyle(style: BubbleStyle) { _bubbleStyle.value = style; put(KEY_BUBBLE_STYLE, style.raw.takeIf { style != BubbleStyle.SOLID }) }

    private val _plainReplies = MutableStateFlow(prefs.getBoolean(KEY_PLAIN_REPLIES, false))
    /** Chat Bubbles › Reply Bubbles off: a bot's replies stand straight on the page, full width. */
    val plainReplies: StateFlow<Boolean> = _plainReplies
    fun setPlainReplies(on: Boolean) {
        _plainReplies.value = on
        prefs.edit().apply { if (on) putBoolean(KEY_PLAIN_REPLIES, true) else remove(KEY_PLAIN_REPLIES) }.apply()
    }

    private val _messageColour = MutableStateFlow(MessageColour.from(str(KEY_MESSAGE_COLOUR)))
    /** Chat Bubbles › Your Message Color. */
    val messageColour: StateFlow<MessageColour> = _messageColour
    fun setMessageColour(c: MessageColour) { _messageColour.value = c; put(KEY_MESSAGE_COLOUR, c.stored) }

    private val _botColours = MutableStateFlow(0)
    /** Bumps when any bot's colour changes, so its open chat repaints. */
    val botColoursChanged: StateFlow<Int> = _botColours
    fun botColour(account: String, profile: String): BotMessageColour.Choice = BotMessageColour.Choice.from(str(BotMessageColour.key(account, profile)) ?: str(BotMessageColour.legacyKey(account, profile)))
    fun setBotColour(account: String, profile: String, choice: BotMessageColour.Choice) {
        prefs.edit().remove(BotMessageColour.legacyKey(account, profile)).apply()
        put(BotMessageColour.key(account, profile), choice.stored)
        _botColours.value++
    }

    private val _chatBackdrop = MutableStateFlow(readBackdrop(CHAT))
    val chatBackdrop: StateFlow<Backdrop> = _chatBackdrop
    private val _appBackdrop = MutableStateFlow(readBackdrop(APP))
    val appBackdrop: StateFlow<Backdrop> = _appBackdrop

    private fun readBackdrop(prefix: String): Backdrop {
        val photo = str("$prefix.photo")?.takeIf { isFileName(it) && File(folder(prefix), it).isFile }
        val source = photo?.let { BackdropSource.Photo(it) }
            ?: BackdropPreset.from(str("$prefix.preset"))?.let { BackdropSource.Preset(it) }
            ?: MessageColour.parseHex(str("$prefix.color"))?.let { BackdropSource.Colour(it) }
        val app = prefix == APP
        val dim = if (prefs.contains("$prefix.dim")) prefs.getInt("$prefix.dim", Backdrop.defaultDim(app)).coerceIn(Backdrop.DIM_RANGE) else Backdrop.defaultDim(app)
        // Chats draw the app's picture while they have none of their own, unless that was turned off.
        val same = !app && prefs.getBoolean("$prefix.sameAsApp", source == null)
        return Backdrop(source, dim, prefs.getBoolean("$prefix.blur", false), same)
    }

    /** Where a place's photo is kept (app-private, never sent). */
    fun folder(prefix: String): File = File(files, if (prefix == APP) "app-background" else "chat-background")
    fun photoFile(app: Boolean, name: String): File = File(folder(if (app) APP else CHAT), name)

    /** Sets a place's picture (null: None). A photo must already be written into [folder]. */
    fun setBackdropSource(app: Boolean, source: BackdropSource?) {
        val prefix = if (app) APP else CHAT
        val old = (if (app) _appBackdrop else _chatBackdrop).value.source
        prefs.edit().apply {
            remove("$prefix.photo"); remove("$prefix.preset"); remove("$prefix.color")
            when (source) {
                is BackdropSource.Photo -> putString("$prefix.photo", source.file)
                is BackdropSource.Preset -> putString("$prefix.preset", source.preset.raw)
                is BackdropSource.Colour -> putString("$prefix.color", MessageColour.hex(source.rgb))
                null -> {}
            }
            // Picking a picture for chats, or None, turns Use App Background off.
            if (!app) putBoolean("$prefix.sameAsApp", false)
        }.apply()
        if (old is BackdropSource.Photo && old != source) photoFile(app, old.file).delete()
        reload()
    }

    fun setBackdropDim(app: Boolean, dim: Int) { prefs.edit().putInt((if (app) APP else CHAT) + ".dim", dim.coerceIn(Backdrop.DIM_RANGE)).apply(); reload() }
    fun setBackdropBlur(app: Boolean, on: Boolean) { prefs.edit().putBoolean((if (app) APP else CHAT) + ".blur", on).apply(); reload() }
    fun setChatsUseAppBackground(on: Boolean) { prefs.edit().putBoolean("$CHAT.sameAsApp", on).apply(); reload() }

    private fun reload() { _chatBackdrop.value = readBackdrop(CHAT); _appBackdrop.value = readBackdrop(APP) }

    /** What a chat draws behind its messages: its own background, or the app's (under the chats' Dim and Blur). */
    fun chatShows(): Backdrop? = chatShows(_chatBackdrop.value, _appBackdrop.value)

    private val _thinkingDrive = MutableStateFlow(ThinkingDrive.from(str(KEY_THINKING_DRIVE)))
    val thinkingDrive: StateFlow<ThinkingDrive> = _thinkingDrive
    fun setThinkingDrive(d: ThinkingDrive) { _thinkingDrive.value = d; put(KEY_THINKING_DRIVE, d.raw) }

    private val _composerStyle = MutableStateFlow(ComposerStyle.from(str(KEY_COMPOSER_STYLE)))
    val composerStyle: StateFlow<ComposerStyle> = _composerStyle
    fun setComposerStyle(s: ComposerStyle) { _composerStyle.value = s; put(KEY_COMPOSER_STYLE, s.raw) }

    private val _links = MutableStateFlow(LinkBrowser.from(str(KEY_LINKS)))
    val linkBrowser: StateFlow<LinkBrowser> = _links
    fun setLinkBrowser(b: LinkBrowser) { _links.value = b; put(KEY_LINKS, b.raw.takeIf { b != LinkBrowser.IN_APP }) }

    private val _swipeLeft = MutableStateFlow(ChatSwipeLeft.from(str(KEY_SWIPE_LEFT)))
    val chatSwipeLeft: StateFlow<ChatSwipeLeft> = _swipeLeft
    fun setChatSwipeLeft(s: ChatSwipeLeft) { _swipeLeft.value = s; put(KEY_SWIPE_LEFT, s.raw) }

    private val _sendWhileBusy = MutableStateFlow(SendWhileBusy.from(str(KEY_SEND_WHILE_BUSY)))
    val sendWhileBusy: StateFlow<SendWhileBusy> = _sendWhileBusy
    fun setSendWhileBusy(m: SendWhileBusy) { _sendWhileBusy.value = m; put(KEY_SEND_WHILE_BUSY, m.raw) }

    private val _rememberFlash = MutableStateFlow(prefs.getBoolean(KEY_REMEMBER_FLASH, false))
    /** Camera › Remember Flash Setting (this phone only). */
    val rememberFlash: StateFlow<Boolean> = _rememberFlash
    fun setRememberFlash(on: Boolean) { _rememberFlash.value = on; prefs.edit().putBoolean(KEY_REMEMBER_FLASH, on).apply() }

    /** Message Reactions: what this phone last wrote to each bot (`<account>|<profile>`), so the switch goes once per value. */
    fun reactionsWritten(account: String, profile: String): Boolean? {
        val k = KEY_REACTIONS_WRITTEN + (account + "|" + profile).hashCode().toUInt().toString(16)
        return if (prefs.contains(k)) prefs.getBoolean(k, false) else null
    }
    fun noteReactionsWritten(account: String, profile: String, on: Boolean) {
        prefs.edit().putBoolean(KEY_REACTIONS_WRITTEN + (account + "|" + profile).hashCode().toUInt().toString(16), on).apply()
    }

    /** Backup & Reset › Reset App Settings: every choice here back to its default, and the photos removed. */
    fun resetAll() {
        prefs.edit().clear().apply()
        _cards.value = WallpaperCards.SOLID
        folder(APP).deleteRecursively(); folder(CHAT).deleteRecursively()
        _bubbleCorners.value = DEFAULT_CORNERS; _bubbleStyle.value = BubbleStyle.SOLID; _plainReplies.value = false
        _messageColour.value = MessageColour.Theme; _botColours.value++; reload()
        _thinkingDrive.value = ThinkingDrive.LIGHTSPEED; _composerStyle.value = ComposerStyle.COMPACT; _links.value = LinkBrowser.IN_APP
        _swipeLeft.value = ChatSwipeLeft.CHATS; _sendWhileBusy.value = SendWhileBusy.AUTO; _rememberFlash.value = false
    }

    /** [sync] Settings from another device were written underneath: the synced ones are read again. */
    internal fun reloadSynced() {
        _bubbleCorners.value = clampCorners(prefs.getInt(KEY_BUBBLE_CORNERS, DEFAULT_CORNERS))
        _bubbleStyle.value = BubbleStyle.from(str(KEY_BUBBLE_STYLE))
        _plainReplies.value = prefs.getBoolean(KEY_PLAIN_REPLIES, false)
        _messageColour.value = MessageColour.from(str(KEY_MESSAGE_COLOUR))
        _thinkingDrive.value = ThinkingDrive.from(str(KEY_THINKING_DRIVE))
        _composerStyle.value = ComposerStyle.from(str(KEY_COMPOSER_STYLE))
        _sendWhileBusy.value = SendWhileBusy.from(str(KEY_SEND_WHILE_BUSY))
        _botColours.value = _botColours.value + 1
    }

    companion object {
        private const val FILE = "hq_chat_look"
        const val APP = "hqn.appBackground"
        const val CHAT = "hqn.chatBackground"
        const val KEY_BUBBLE_CORNERS = "hqn.theme.bubbleCorners"
        const val KEY_BUBBLE_STYLE = "hqn.theme.bubbleStyle"
        const val KEY_PLAIN_REPLIES = "hqn.theme.plainReplies"
        const val KEY_MESSAGE_COLOUR = "hqn.theme.messageColour"
        const val KEY_THINKING_DRIVE = "hqn.thinkingDrive"
        const val KEY_COMPOSER_STYLE = "hqn.composerStyle"
        const val KEY_LINKS = "hqn.links.browser"
        const val KEY_SWIPE_LEFT = "hqn.chatSwipeLeft"
        const val KEY_SEND_WHILE_BUSY = "hqn.sendWhileBusy"
        const val KEY_REMEMBER_FLASH = "hqn.camera.rememberFlash"
        const val KEY_REACTIONS_WRITTEN = "hqn.reactions.written."
        const val DEFAULT_CORNERS = 18
        val CORNER_RANGE = 0..24

        fun clampCorners(dp: Int): Int = dp.coerceIn(CORNER_RANGE)

        /** What a chat draws: the app's picture under the chats' own Dim and Blur while Use App Background is on. */
        fun chatShows(chat: Backdrop, app: Backdrop): Backdrop? =
            if (chat.sameAsApp) app.source?.let { chat.copy(source = it) } else chat.takeIf { it.source != null }

        /** A photo's name in its folder: letters, digits, dot, dash and underscore only. */
        fun isFileName(name: String): Boolean = name.isNotEmpty() && name.length <= 64 && name.all { it.isLetterOrDigit() || it in "._-" } && !name.startsWith(".")

        @Volatile private var instance: ChatLookPrefs? = null

        fun get(context: Context): ChatLookPrefs = instance ?: synchronized(this) {
            instance ?: ChatLookPrefs(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE), context.applicationContext.filesDir).also { instance = it }
        }
    }
}
