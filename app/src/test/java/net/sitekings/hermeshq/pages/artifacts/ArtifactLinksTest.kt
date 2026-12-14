package net.sitekings.hermeshq.pages.artifacts

import net.sitekings.hermeshq.more.Tiles
import net.sitekings.hermeshq.net.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Links in a note (upstream `ArtifactLinksTests` vectors) and Artifacts' pins. */
class ArtifactLinksTest {
    @Test fun linksAreClassified() {
        assertEquals(ArtifactLinks.Kind.External("https://example.com/a"), ArtifactLinks.classify(" https://example.com/a "))
        assertEquals(ArtifactLinks.Kind.External("https://example.com"), ArtifactLinks.classify("//example.com"))
        assertEquals(ArtifactLinks.Kind.External("https://www.example.com"), ArtifactLinks.classify("www.example.com"))
        assertEquals(ArtifactLinks.Kind.Hash("Next steps"), ArtifactLinks.classify("#Next%20steps"))
        assertEquals(ArtifactLinks.Kind.Inert, ArtifactLinks.classify("#"))
        assertEquals(ArtifactLinks.Kind.Inert, ArtifactLinks.classify("javascript:alert(1)"))
        assertEquals(ArtifactLinks.Kind.Inert, ArtifactLinks.classify("mailto:a@example.com"))
        assertEquals(ArtifactLinks.Kind.Inert, ArtifactLinks.classify("data:text/html,x"))
        assertEquals(ArtifactLinks.Kind.File("notes/my plan.md", "goals"), ArtifactLinks.classify("notes/my%20plan.md#goals"))
        assertEquals(ArtifactLinks.Kind.File("file:///home/a.md", null), ArtifactLinks.classify("file:///home/a.md"))
        assertEquals(ArtifactLinks.Kind.File("C:\\notes\\a.md", null), ArtifactLinks.classify("C:\\notes\\a.md"))
        assertEquals(ArtifactLinks.Kind.Inert, ArtifactLinks.classify("a%00b.md"))
        assertEquals(ArtifactLinks.Kind.Inert, ArtifactLinks.classify("   "))
    }

    @Test fun linkedNotePaths() {
        assertEquals("/home/demo/notes/b.md", ArtifactLinks.linkedNotePath("/home/demo/notes/a.md", "b.md"))
        assertEquals("/home/demo/b.md", ArtifactLinks.linkedNotePath("/home/demo/notes/a.md", "../b.md"))
        assertEquals("/b.md", ArtifactLinks.linkedNotePath("/a.md", "../../b.md"))
        assertEquals("/etc/x.md", ArtifactLinks.linkedNotePath("/home/a.md", "file:///etc/x.md"))
        assertEquals("~/x.md", ArtifactLinks.linkedNotePath("/home/a.md", "~/x.md"))
        assertEquals("../x.md", ArtifactLinks.linkedNotePath("a.md", "../x.md"))
        assertEquals("notes/c.md", ArtifactLinks.linkedNotePath("notes/a.md", "./c.md"))
        assertEquals("plan.md", ArtifactLinks.name("notes/plan.md"))
    }

    @Test fun aNotesOwnLinksAreMadeFollowable() {
        val note = "See [plan](plan.md#goals) and [site](https://example.com) and ![pic](a.png).\n```\n[code](x.md)\n```\n[top](#intro)"
        val made = ArtifactLinks.linkable(note)
        val links = Regex("""\]\((https://${ArtifactLinks.NOTE_HOST}/\?l=[^)]+)\)""").findAll(made).map { ArtifactLinks.noteLink(it.groupValues[1]) }.toList()
        assertEquals(listOf("plan.md#goals", "#intro"), links)
        assertEquals(true, made.contains("[site](https://example.com)"))
        assertEquals(true, made.contains("![pic](a.png)"))
        assertEquals(true, made.contains("[code](x.md)"))
        assertNull(ArtifactLinks.noteLink("https://example.com/?l=x"))
    }

    @Test fun pinsAreArtifacts() {
        val r = ArtifactRecord("default\u001Fs1:/home/a.md", ArtifactKind.FILE, "/home/a.md", "file:///home/a.md", "a.md", "s1", null, "Plan", 1.0e12)
        val record = ArtifactPinning.record(r, 100.0)
        assertEquals("default\u001F/home/a.md", record.str("id"))
        assertEquals("file", record.str("kind")); assertEquals("default", record.str("profile"))
        assertEquals("default\u001F/home/a.md", ArtifactPinning.key(r))
        val pin = Tiles.Pin("default\u001F/home/a.md", Tiles.Kind.FILE, "/home/a.md", "a.md", "default", "s1", "Plan", 100.0, Tiles.Size.SMALL, null, null, null)
        val back = ArtifactPinning.asRecord(pin)
        assertEquals("pin:default\u001F/home/a.md", back.id); assertEquals(100_000.0, back.timestamp, 0.0); assertEquals("file:///home/a.md", back.href)
        val other = pin.copy(id = "scout\u001F/x.png", profile = "scout", value = "/x.png", label = "x.png", sessionTitle = "Checks")
        assertEquals(listOf(other), ArtifactPinning.visible(listOf(pin, other), "scout", ""))
        assertEquals(listOf(other), ArtifactPinning.visible(listOf(pin, other), "all", "check"))
        val linked = ArtifactLinks.linkedRecord(r, "/home/b.md")
        assertEquals("b.md", linked.label); assertEquals(r.sessionId, linked.sessionId); assertEquals("/home/b.md", linked.value)
    }
}
