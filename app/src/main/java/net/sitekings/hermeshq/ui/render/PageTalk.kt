package net.sitekings.hermeshq.ui.render

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import net.sitekings.hermeshq.more.LiveTileRules
import net.sitekings.hermeshq.net.str

/**
 * [page-talk] How a page opened from a chat talks back (upstream `HTMLPageSheet` talk-back and `PageComment`):
 * `window.hermes.send(prompt)` / `data-hermes-send`, answered through `__hermesAck`, and the comment script that names
 * the part of the page a comment is about. Everything the page posts is untrusted: it is checked and size-limited
 * here, and nothing reaches the chat without the person's own Send.
 */
object PageTalk {
    /** The page's channel to the app (a JavaScript interface on the page's private origin only). */
    const val CHANNEL = "__hqPage"
    /** The longest message a post may carry before it is read at all. */
    const val MAX_POST = 8 * 1024

    /** What the page that talks gets first (upstream `prelude(talks:)`): `window.hermes.send` and `data-hermes-send`. */
    val prelude = """
        (function(){if(window.hermes)return;var n=0,w={};window.__hermesAck=function(id,r){var f=w[id];delete w[id];if(f)f(r)};
        window.hermes={send:function(p){return new Promise(function(res){var id=++n;w[id]=res;
        try{window.$CHANNEL.post(JSON.stringify({id:id,prompt:String(p)}))}catch(e){delete w[id];res({ok:false,error:'undelivered'})}})}};
        document.addEventListener('click',function(e){var t=e.target&&e.target.closest&&e.target.closest('[data-hermes-send]');
        if(t){e.preventDefault();window.hermes.send(t.getAttribute('data-hermes-send'))}},true);})();
    """.trimIndent()

    /** The page's side of commenting (upstream `PageComment.script`), asleep until `__hqComment.set(true)`. */
    fun commentScript(accent: String): String = """
        (function(){if(window.__hqComment)return;var A='var(--accent,$accent)',on=false,ring=null,held=null,touch=null,last=0;
        function post(m){try{window.$CHANNEL.post(JSON.stringify({id:0,comment:m}))}catch(e){}}
        function box(){if(!ring){ring=document.createElement('div');ring.setAttribute('data-hq-comment-ring','');
        ring.style.cssText='position:fixed;z-index:2147483647;pointer-events:none;box-sizing:border-box;border:1.5px solid '+A+
        ';border-radius:8px;background:color-mix(in srgb,'+A+' 12%,transparent);opacity:0;transition:opacity .12s ease-out';
        document.documentElement.appendChild(ring)}return ring}
        function put(r){var b=box(),p=4;b.style.left=(r.left-p)+'px';b.style.top=(r.top-p)+'px';
        b.style.width=(r.width+2*p)+'px';b.style.height=(r.height+2*p)+'px';b.style.opacity='1'}
        function hide(){if(ring)ring.style.opacity='0'}
        function pick(x,y){var e=document.elementFromPoint(x,y);if(!e||e===document.documentElement||e===document.body)return null;
        var s=e.closest&&e.closest('svg');if(s&&e!==s){var r=e.getBoundingClientRect();if(r.width<24||r.height<24)e=s}return e}
        var names={P:'Paragraph',BUTTON:'Button',A:'Link',IMG:'Picture',SVG:'Chart',CANVAS:'Chart',TABLE:'Table',TR:'Row',
        TD:'Cell',TH:'Column',LI:'List item',UL:'List',OL:'List',INPUT:'Field',TEXTAREA:'Field',SELECT:'Menu',LABEL:'Label',
        VIDEO:'Video',NAV:'Menu bar',SECTION:'Section',ARTICLE:'Section',HEADER:'Header',FOOTER:'Footer',FORM:'Form',
        BLOCKQUOTE:'Quote',PRE:'Code',CODE:'Code',FIGURE:'Figure',SPAN:'Text',STRONG:'Text',EM:'Text',B:'Text',I:'Text'};
        function kind(e){var t=e.tagName.toUpperCase();if(/^H[1-6]${'$'}/.test(t))return'Heading';
        if(e.getAttribute('role')==='button')return'Button';return names[t]||'Part'}
        function words(e){var t=e.getAttribute('aria-label')||e.getAttribute('alt')||e.getAttribute('title')||e.innerText||e.textContent||'';
        return t.replace(/\s+/g,' ').trim().slice(0,160)}
        function where(e){var out=[];for(var n=e;n&&n.tagName&&n!==document.body&&out.length<4;n=n.parentElement){
        var s=n.tagName.toLowerCase();if(n.id)s+='#'+n.id;else if(typeof n.className==='string'&&n.className.trim())
        s+='.'+n.className.trim().split(/\s+/)[0];out.unshift(s)}return out.join(' > ').slice(0,300)}
        function tell(k,label,text,path,r){post({kind:k,label:label,text:text,path:path,x:r.left,y:r.top,w:r.width,h:r.height,
        vw:document.documentElement.clientWidth})}
        function choose(x,y){var sel=window.getSelection&&window.getSelection(),q=sel&&!sel.isCollapsed?String(sel).replace(/\s+/g,' ').trim():'';
        if(q&&sel.rangeCount){var r=sel.getRangeAt(0).getBoundingClientRect();held={rect:function(){return sel.rangeCount?sel.getRangeAt(0).getBoundingClientRect():r}};
        put(r);var n=sel.anchorNode;tell('text','Selected text',q.slice(0,300),where(n&&(n.nodeType===1?n:n.parentElement)||document.body),r);return}
        var e=pick(x,y);if(!e)return;held={rect:function(){return e.getBoundingClientRect()}};var b=e.getBoundingClientRect();
        put(b);tell('element',kind(e),words(e),where(e),b)}
        function eat(ev){if(on){ev.stopImmediatePropagation()}}
        window.addEventListener('click',function(ev){if(!on)return;ev.preventDefault();ev.stopImmediatePropagation();
        if(Date.now()-last<600)return;last=Date.now();choose(ev.clientX,ev.clientY)},true);
        window.addEventListener('touchstart',function(ev){if(!on)return;var t=ev.touches[0];
        touch=ev.touches.length===1?{x:t.clientX,y:t.clientY,at:Date.now()}:null},{capture:true,passive:true});
        window.addEventListener('touchend',function(ev){if(!on||!touch)return;var t=ev.changedTouches[0],s=touch;touch=null;
        if(Math.abs(t.clientX-s.x)>10||Math.abs(t.clientY-s.y)>10||Date.now()-s.at>600)return;
        ev.preventDefault();ev.stopImmediatePropagation();last=Date.now();choose(t.clientX,t.clientY)},{capture:true,passive:false});
        ['mousedown','mouseup','pointerdown','pointerup','dblclick','submit'].forEach(function(n){window.addEventListener(n,eat,true)});
        window.addEventListener('scroll',function(){if(!on)return;if(held)put(held.rect());else hide()},true);
        window.__hqComment={set:function(v){on=!!v;held=null;hide();var d=document.documentElement;
        if(on)d.setAttribute('data-hq-commenting','');else d.removeAttribute('data-hq-commenting')},
        release:function(){held=null;hide()},
        sent:function(){held=null;if(!ring)return;ring.style.background='color-mix(in srgb,'+A+' 30%,transparent)';
        setTimeout(function(){if(ring){ring.style.opacity='0';setTimeout(function(){if(ring)ring.style.background='color-mix(in srgb,'+A+' 12%,transparent)'},160)}},180)}};
        var st=document.createElement('style');st.textContent='html[data-hq-commenting],html[data-hq-commenting] *{cursor:crosshair!important}';
        (document.head||document.documentElement).appendChild(st)})();
    """.trimIndent()

    /** The page's own HTML with the talk scripts put first in its head, before anything of the page runs. */
    fun inject(html: String, accent: String): String {
        val scripts = "<script>$prelude</script><script>${commentScript(accent)}</script>"
        val head = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(html)
        if (head != null) return html.substring(0, head.range.last + 1) + scripts + html.substring(head.range.last + 1)
        val doctype = Regex("<!doctype[^>]*>", RegexOption.IGNORE_CASE).find(html)?.takeIf { it.range.first == 0 }
        return if (doctype != null) html.substring(0, doctype.range.last + 1) + scripts + html.substring(doctype.range.last + 1) else scripts + html
    }

    /** One post from the page, read (anything else is dropped). */
    sealed class Post {
        data class Prompt(val id: Int, val prompt: String) : Post()
        data class Comment(val target: Target) : Post()
        data object Escape : Post()
    }

    fun read(message: String): Post? {
        if (message.length > MAX_POST) return null
        val o = runCatching { net.sitekings.hermeshq.net.HermesJson.parseToJsonElement(message) }.getOrNull() as? JsonObject ?: return null
        (o["comment"] as? JsonObject)?.let { c ->
            if (c.str("kind") == "escape") return Post.Escape
            return Target.of(c)?.let { Post.Comment(it) }
        }
        val id = (o["id"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return null
        val prompt = (o["prompt"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        return Post.Prompt(id, prompt)
    }

    /**
     * Why an ask is answered without asking the person (upstream order): "empty", "refused" (a card-approval or system
     * prefix), "too_long" (over 500, rejected never cut), "busy" (one is being confirmed), "throttled" (one a second).
     */
    class Gate(private val clock: () -> Long = System::currentTimeMillis) {
        var confirming = false
            private set
        private var lastIntent = 0L

        fun check(prompt: String): String? {
            val p = prompt.trim()
            if (p.isEmpty()) return "empty"
            if (LiveTileRules.isForbiddenPrompt(p)) return "refused"
            if (p.length > LiveTileRules.MAX_INTENT) return "too_long"
            if (confirming) return "busy"
            if (lastIntent != 0L && clock() - lastIntent < LiveTileRules.INTENT_GAP_MS) return "throttled"
            confirming = true
            return null
        }

        /** The person answered: Send ([sent] true) starts the gap; Cancel only frees the gate. */
        fun answered(sent: Boolean) {
            confirming = false
            if (sent) lastIntent = clock()
        }
    }

    /** The confirmation's words (upstream: the exact prompt with the page and bot named). */
    fun confirmTitle(botName: String) = "Send Message to $botName?"
    fun confirmMessage(page: String, prompt: String) = "“$page” wants to send this message:\n\n$prompt"
    fun sentStatus(botName: String) = "Sent to $botName · the page updates when it answers"

    /** The part of the page a comment is about (upstream `PageComment.Target`). */
    data class Target(val kind: String, val label: String, val text: String, val path: String) {
        /** `Heading · “Replies per 100 follow-ups”`. */
        val caption: String get() {
            val words = if (text.length > 60) text.take(58) + "…" else text
            return if (words.isEmpty()) label else "$label · “$words”"
        }

        companion object {
            fun of(o: JsonObject): Target? {
                val kind = o.str("kind")?.takeIf { it == "element" || it == "text" } ?: return null
                // A target names where it is; one without its box is not the comment script's.
                if (listOf("x", "y", "w", "h").any { (o[it] as? JsonPrimitive)?.doubleOrNull == null }) return null
                return Target(
                    kind,
                    label = (o.str("label") ?: "Part").take(40),
                    text = (o.str("text") ?: "").take(300),
                    path = (o.str("path") ?: "").take(300),
                )
            }
        }
    }

    /** What the bot is sent, and the shorter words of the chat's bubble (upstream `PageComment.message`). */
    fun message(note: String, target: Target, file: String): Pair<String, String> {
        val part = when {
            target.kind == "text" -> "the words “${target.text}”"
            target.text.isEmpty() -> "the ${target.label.lowercase()}"
            else -> "the ${target.label.lowercase()} “${target.text}”"
        }
        val display = "On $file, about $part:\n$note"
        val place = if (target.path.isEmpty()) "" else "\n(In the page’s markup: ${target.path})"
        return (display + place + "\nChange the page’s file in place.") to display
    }

    private val commentTail = Regex("""(?:\n\(In the page’s markup: [^\n]*\))?\nChange the page’s file in place\.\s*$""")

    /**
     * A page comment's bubble words when it comes back from history (the stored row holds the whole [message]): the
     * display part alone, as the bubble showed it when sent; null for anything else.
     */
    fun bubbleWords(text: String): String? {
        if (!text.startsWith("On ") || !text.contains(", about ")) return null
        val m = commentTail.find(text) ?: return null
        return text.substring(0, m.range.first).takeIf { it.contains(":\n") }
    }
}

/**
 * The chat a page was opened from, as the page may talk to it (upstream `HTMLPageSheet.Source`): its bot's name, [send]
 * for `window.hermes.send` (a hidden turn, no bubble), and [comment] for a comment on the page (your own message: the
 * bot gets the whole text, the bubble shows the shorter display words).
 */
class PageTalkTarget(
    val botName: String,
    val send: (String) -> Unit,
    val comment: (text: String, display: String) -> Unit = { text, _ -> send(text) },
)

/** Provided by the chat on show; null where a page has no chat to hear it (then it doesn't talk). */
val LocalPageTalk = androidx.compose.runtime.staticCompositionLocalOf<PageTalkTarget?> { null }
