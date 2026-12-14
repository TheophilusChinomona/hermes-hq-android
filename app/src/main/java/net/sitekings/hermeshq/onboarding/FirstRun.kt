package net.sitekings.hermeshq.onboarding

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.sitekings.hermeshq.model.Bot

/**
 * The first run (upstream App/Onboarding: `OnboardingGate`, `FirstRunArrival`, docs/spec/3x-onboarding.md §3.2 and the
 * "Hermes arrives" redraw). A signed-out launch that never signed in before opens on the welcome; anyone else opens
 * on the sign-in form as before. A sign-in (or Try the Demo) made from the drawn first run ends on "Hermes is here.",
 * once; an existing install never sees either.
 */
object FirstRun {
    enum class Entry { WELCOME, FORM }
    enum class Step { HELLO, WHERE, NOTE, GET_HERMES, CONNECT }

    /** iOS's key (DECISION D1): set once the app has shown signed in; Sign Out keeps it. */
    const val KEY_SIGNED_IN_BEFORE = "hq.onboarding.signedInBefore"
    private const val FILE = "hq_onboarding"

    private var prefs: SharedPreferences? = null
    private var signedInBeforeMemory = false

    /** Set while the welcome's flow is on screen: a sign-in from it ends on the arrival. */
    @Volatile var drawn = false
    private val _arriving = MutableStateFlow(false)
    /** "Hermes is here." is due (or showing) over the app. */
    val arriving: StateFlow<Boolean> = _arriving

    fun init(context: Context) {
        if (prefs == null) prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    var signedInBefore: Boolean
        get() = prefs?.getBoolean(KEY_SIGNED_IN_BEFORE, false) ?: signedInBeforeMemory
        set(value) { signedInBeforeMemory = value; prefs?.edit()?.putBoolean(KEY_SIGNED_IN_BEFORE, value)?.apply() }

    /**
     * Which screen a signed-out launch starts on: the form whenever there is anything to go on (a link's address, a
     * saved gateway to sign back in to, a notice) or this phone signed in before; else the welcome.
     */
    fun entry(linkAddress: String?, prefillAddress: String?, notice: String?, signedInBefore: Boolean, savedGateways: Int): Entry {
        fun has(s: String?) = !s.isNullOrBlank()
        return if (has(linkAddress) || has(prefillAddress) || has(notice) || signedInBefore || savedGateways > 0) Entry.FORM else Entry.WELCOME
    }

    /** The app showed signed in: from now on, a signed-out launch opens on the form. A drawn first run arrives. */
    fun signedIn() {
        signedInBefore = true
        if (drawn) { drawn = false; _arriving.value = true }
    }

    fun arrived() { _arriving.value = false }

    // [first-run] The first words (upstream `ArrivalFirstWords`): once Say Hello has opened the arriving bot's chat, its
    // own Hermes writes the first message, asked with a turn that shows no bubble. Keyed by gateway account and chat.
    private val greetings = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Say Hello is opening [storedId] on [account]: that chat greets once, when it shows. */
    fun expectGreeting(account: String, storedId: String) { greetings += "$account\u001F$storedId" }

    /** True once, for the chat Say Hello opened (the greeting is due there). */
    fun takeGreeting(account: String, storedId: String): Boolean = greetings.remove("$account\u001F$storedId")

    /**
     * Whether the greeting goes out (upstream `start`): only into a quiet chat — no reply running, nothing waiting,
     * nothing typed, and the newest message not yours (it is already waiting for an answer).
     */
    fun greets(running: Boolean, queued: Int, typed: String, lastIsMine: Boolean): Boolean =
        !running && queued == 0 && typed.isEmpty() && !lastIsMine

    // [first-run] After the greeting (upstream `ArrivalFirstWords`): starters at once, and once Hermes has said hello
    // in a chat still untouched, the "Get a Ping When It's Done" card while the system can still ask.
    enum class FirstWordsStep { PING, STARTERS, DONE }

    fun firstWordsStep(replied: Boolean, running: Boolean, engaged: Boolean, canAsk: Boolean): FirstWordsStep = when {
        engaged -> FirstWordsStep.DONE
        replied && !running && canAsk -> FirstWordsStep.PING
        else -> FirstWordsStep.STARTERS
    }

    /** The ping card asked once on this phone (the system's own prompt is not asked from it again). */
    var pingAsked: Boolean
        get() = prefs?.getBoolean(KEY_PING_ASKED, false) ?: pingAskedMemory
        set(value) { pingAskedMemory = value; prefs?.edit()?.putBoolean(KEY_PING_ASKED, value)?.apply() }
    private var pingAskedMemory = false
    const val KEY_PING_ASKED = "hq.onboarding.pingAsked"

    /** Tests: nothing remembered. */
    fun resetForTests() { prefs = null; signedInBeforeMemory = false; pingAskedMemory = false; drawn = false; _arriving.value = false; greetings.clear() }

    /** The bot whose face arrives: the profile named "default", else the one marked default, else the first. */
    fun arriving(bots: List<Bot>): Bot? = bots.firstOrNull { it.profile == "default" } ?: bots.firstOrNull { it.isDefault } ?: bots.firstOrNull()

    /** The others who came with it. */
    fun others(bots: List<Bot>): List<Bot> { val main = arriving(bots) ?: return emptyList(); return bots.filter { it.profile != main.profile } }
}

/** Every word of the first run, iOS's (`OnboardingCopy`, `OnboardingCopy.Arrival`), with "phone" for "iPhone". */
object FirstRunCopy {
    const val BRAND = "HQ"
    const val HEADING_1 = "Your Hermes,"
    const val HEADING_2 = "wherever you are."
    const val HELLO_LEAD = "Ask from anywhere. Get a ping the moment it’s done."
    const val TRUST = "It stays on your computer. Only you get in."
    const val START = "Get Started"
    const val HAVE_ADDRESS = "I Already Have an Address"

    const val WHERE_EYEBROW = "Step 1 of 3"
    const val WHERE_HEADING = "Where is your Hermes?"
    const val WHERE_LEAD = "HQ connects to the Hermes you already use."
    const val COMPUTER_TITLE = "On my computer"
    const val COMPUTER_TEXT = "A Mac, Linux, Windows or a server."
    const val CLOUD_TITLE = "On Hermes Cloud"
    const val CLOUD_TEXT = "Nous runs it for you. Just sign in."
    const val NONE_TITLE = "I don’t have one yet"
    const val NONE_TEXT = "See the two ways to get one."

    const val NOTE_EYEBROW = "Step 2 of 3"
    const val NOTE_HEADING = "Send your Hermes this note."
    const val NOTE_LEAD = "Send it wherever you already chat with it. Hermes sets up its own computer."
    const val NOTE_TO = "To my Hermes"
    const val READ_ALL = "Read it all"
    const val SEND = "Send to My Hermes"
    const val COPY = "Copy It Instead"
    const val SENT_HEADING = "Sent. Hermes is on it."
    const val SENT_LEAD = "You can leave. The link brings you right back."
    val next = listOf(
        "Hermes sets itself up" to "About five minutes. Nothing for you to do.",
        "It sends you a link" to "In the same chat you sent the note to.",
        "Tap the link" to "It opens HQ, ready to sign in.",
    )
    const val NOTE_HAVE_ADDRESS = "I Have the Address"
    const val WHOLE_NOTE = "The Note"
    const val DONE = "Done"
    const val COPIED = "Copied. Paste it into your chat with Hermes."
    const val COULD_NOT_SHARE = "Couldn’t open sharing. Tap Copy instead."

    const val GET_HEADING = "Get Hermes first."
    const val GET_LEAD = "Hermes is the AI agent that HQ talks to. There are two ways to get one."
    const val GET_CLOUD_TITLE = "Start one on Hermes Cloud"
    const val GET_CLOUD_TEXT = "Nous runs it for you: no computer needed. It runs on your Nous account."
    const val INSTALL_TITLE = "Install it on a computer"
    const val INSTALL_TEXT = "Opens the Hermes guide. Follow it on a Mac, Linux, Windows or a server."
    const val INSTALLED = "I’ve Installed Hermes"
    const val GET_AFTER = "After you install it, come back here and tap I’ve Installed Hermes."
    const val HERMES_GUIDE = "https://hermes-agent.nousresearch.com/docs/"
    fun couldNotOpenGuide(address: String) = "Couldn’t open the guide. Open this address in a browser: $address"

    const val HERE_HEADING = "Hermes is here."
    const val HERE_LEAD = "The same one that runs on your computer. Now it goes where you go."
    fun others(count: Int) = if (count == 1) "and 1 more agent came with it" else "and $count more agents came with it"
    const val SAY_HELLO = "Say Hello"
    const val PING_TITLE = "Get a Ping When It’s Done"
    const val PING_BODY = "HQ can tell you the moment Hermes finishes or needs you. Android asks next."
    const val PING_ON = "Turn On"
    const val PINGS_ON = "Pings are on."
    /** Each goes out as a typed message would. */
    val STARTERS = listOf("What can you do for me?", "What are you working on?", "Show me around")

    /**
     * For the person's own Hermes, sent with no bubble once the chat has opened: it writes the first message itself
     * (upstream `OnboardingCopy.Arrival.greetingPrompt`, naming the Android app and "phone" for the iPhone). Text for an
     * agent: straight apostrophes.
     */
    const val GREETING_PROMPT =
        "I've just connected you to Hermes HQ, the Android app for Hermes, for the first time, and I'm looking at this chat on my phone right now. " +
            "Say hello in one or two short sentences, in your own voice, and use my name if you know it. " +
            "Tell me I can ask you anything from here and that you'll let me know when it's done. " +
            "Don't use any tools, don't list what you can do, and don't mention this message."
    const val BACK = "Back"

    const val CONNECT_COMMAND = "curl -fsSL https://raw.githubusercontent.com/mrcharlesiv/hermes-hq/main/connect.sh | sh"

    /** The note for the person's own Hermes (`HERMES_CONNECT_PROMPT`), text for an agent, naming the Android app. */
    val note = """
        Please connect this computer to HQ, the Android app for Hermes, so I can reach you from anywhere and sign in with my Nous account.

        Run this in your terminal, on this computer itself (if your terminal runs in a container, sandbox or another machine, stop and tell me):
        $CONNECT_COMMAND -s -- --agent

        It's safe to run again and again. Each time it either finishes or prints a NEXT STEP. If the next step is for you, do it. If it's for me (a link to open, a code, or a command that needs my password), send it to me word for word and wait until I say I've done it. Then run the command again, until it says DONE.

        It uses Tailscale on this computer (free) to give it an address my phone can reach; my phone doesn't need Tailscale. Never send me files from this computer, and put any file path you mention in backticks.

        When it says DONE, send me the address it prints and tell me to paste it into HQ and tap Sign in with Nous. If it says it can't run on this computer, tell me why.
    """.trimIndent()

    /** The start of the note, as the card shows it: its first sentence up to " and sign in", in curly quotes, trailing off. */
    fun excerpt(note: String): String {
        val line = note.lineSequence().firstOrNull() ?: note
        var cut = line.indexOf(" and sign in").let { if (it >= 0) line.substring(0, it) else line }
        while (cut.isNotEmpty() && cut.last() in ".,  ") cut = cut.dropLast(1)
        return "“$cut…”"
    }
}
