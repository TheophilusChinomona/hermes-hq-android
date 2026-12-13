package net.sitekings.hermeshq.profiles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

/** The profile folder name read from a `.tar.gz`'s headers (what `import_profile` names the profile after). */
class ArchivePeekTest {
    private fun header(name: String, size: Int, type: Char, prefix: String = ""): ByteArray {
        val h = ByteArray(512)
        name.toByteArray().copyInto(h, 0)
        "0000644".toByteArray().copyInto(h, 100)
        String.format("%011o", size).toByteArray().copyInto(h, 124)
        h[156] = type.code.toByte()
        "ustar".toByteArray().copyInto(h, 257)
        prefix.toByteArray().copyInto(h, 345)
        return h
    }

    private fun entry(out: ByteArrayOutputStream, name: String, data: ByteArray, type: Char = '0', prefix: String = "") {
        out.write(header(name, data.size, type, prefix))
        out.write(data)
        out.write(ByteArray((512 - data.size % 512) % 512))
    }

    private fun gz(build: (ByteArrayOutputStream) -> Unit): ByteArrayInputStream {
        val tar = ByteArrayOutputStream().also(build).apply { write(ByteArray(1024)) }.toByteArray()
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(tar) }
        return ByteArrayInputStream(out.toByteArray())
    }

    @Test fun singleRoot() {
        val input = gz {
            entry(it, "coder/", ByteArray(0), '5')
            entry(it, "coder/config.yaml", "model: x\n".toByteArray())
            entry(it, "coder/skills/a/SKILL.md", ByteArray(700) { 'a'.code.toByte() })
        }
        assertEquals("coder", ArchivePeek.rootName(input))
    }

    @Test fun paxPathAndUstarPrefix() {
        val pax = "30 path=research/very/long/x.md\n".toByteArray()
        val input = gz {
            entry(it, "PaxHeader/x", pax, 'x')
            entry(it, "ignored-short-name", "x".toByteArray())
            entry(it, "file.md", "y".toByteArray(), prefix = "research/deep")
        }
        assertEquals("research", ArchivePeek.rootName(input))
    }

    @Test fun twoRootsOrNotGzip() {
        assertNull(ArchivePeek.rootName(gz { entry(it, "a/x", "1".toByteArray()); entry(it, "b/y", "2".toByteArray()) }))
        assertNull(ArchivePeek.rootName(ByteArrayInputStream("not an archive".toByteArray())))
    }

    @Test fun safeNames() {
        assertEquals("coder.tar.gz", ProfileShare.safeName("coder.tar.gz"))
        assertEquals("my-profile-.tar.gz", ProfileShare.safeName("my\"profile\""))
        assertEquals("a-b.tgz", ProfileShare.safeName("a/b.tgz"))
    }
}
