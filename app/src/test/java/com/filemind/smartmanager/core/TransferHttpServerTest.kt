package com.filemind.smartmanager.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipInputStream

class TransferHttpServerTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var root: File
    private lateinit var srv: TransferHttpServer
    private var port = 0
    private val pin = "123456"

    @Before fun up() {
        root = tmp.newFolder("storage"); File(root, "hello.txt").writeText("hi there"); File(root, "Docs").mkdir()
        tmp.newFolder("outside"); File(tmp.root, "outside/secret.txt").writeText("no")
        srv = TransferHttpServer({ listOf(root) }, pin); port = srv.start(0)
    }
    @After fun down() { srv.stop() }

    private fun e(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun get(path: String): Pair<Int, String> {
        val c = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        val code = c.responseCode
        val body = (if (code < 400) c.inputStream else c.errorStream)?.readBytes()?.toString(Charsets.UTF_8) ?: ""
        return code to body
    }
    private fun put(path: String, data: ByteArray): Int {
        val c = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        c.requestMethod = "PUT"; c.doOutput = true; c.setFixedLengthStreamingMode(data.size)
        c.outputStream.use { it.write(data) }
        return c.responseCode
    }

    @Test fun withoutPinOnlyTheLoginPageIsShown() {
        val (code, body) = get("/")
        assertEquals(200, code); assertFalse(body.contains("hello.txt")); assertTrue(body.contains("<input"))
        assertEquals(401, get("/ls?k=000000&p=${e(root.path)}").first)
    }

    @Test fun listingAndDownload() {
        val (code, body) = get("/ls?k=$pin&p=${e(root.path)}")
        assertEquals(200, code); assertTrue(body.contains("hello.txt")); assertTrue(body.contains("Docs"))
        assertEquals("hi there", get("/dl?k=$pin&p=${e(File(root, "hello.txt").path)}").second)
    }

    @Test fun uploadNeverOverwrites() {
        assertEquals(200, put("/put?k=$pin&p=${e(root.path)}&name=${e("جديد.txt")}", "data".toByteArray()))
        assertEquals("data", File(root, "جديد.txt").readText())
        assertEquals(409, put("/put?k=$pin&p=${e(root.path)}&name=${e("جديد.txt")}", "other".toByteArray()))
        assertEquals("data", File(root, "جديد.txt").readText())
        assertEquals(409, put("/put?k=$pin&p=${e(root.path)}&name=hello.txt", "x".toByteArray()))
        assertEquals("hi there", File(root, "hello.txt").readText())
    }

    @Test fun cannotLeaveTheStorageOrUseBadNames() {
        assertEquals(403, get("/ls?k=$pin&p=${e(root.path + "/../outside")}").first)
        assertEquals(404, get("/dl?k=$pin&p=${e(File(tmp.root, "outside/secret.txt").path)}").first)
        assertEquals(400, put("/put?k=$pin&p=${e(root.path)}&name=${e("../evil.txt")}", "x".toByteArray()))
        assertFalse(File(tmp.root, "evil.txt").exists())
    }

    @Test fun androidDataIsOffLimits() {
        File(root, "Android/data/app").mkdirs()
        assertEquals(403, get("/ls?k=$pin&p=${e(File(root, "Android/data").path)}").first)
    }

    @Test fun wholeFolderDownloadsAsZip() {
        File(root, "Docs/sub").mkdirs(); File(root, "Docs/a.txt").writeText("A"); File(root, "Docs/sub/b.txt").writeText("B"); File(root, "Docs/.hidden.part").writeText("x")
        val c = URL("http://127.0.0.1:$port/zip?k=$pin&p=${e(File(root, "Docs").path)}").openConnection() as HttpURLConnection
        assertEquals(200, c.responseCode)
        val names = HashMap<String, String>()
        ZipInputStream(c.inputStream).use { z -> while (true) { val en = z.getNextEntry() ?: break; names[en.name] = z.readBytes().toString(Charsets.UTF_8) } }
        assertEquals(mapOf("a.txt" to "A", "sub/b.txt" to "B"), names)
    }

    @Test fun uploadAFolderKeepsItsStructure() {
        assertEquals(200, put("/put?k=$pin&p=${e(root.path)}&name=x.txt&rel=${e("MyDir/inner")}", "1".toByteArray()))
        assertEquals("1", File(root, "MyDir/inner/x.txt").readText())
        assertEquals(400, put("/put?k=$pin&p=${e(root.path)}&name=x.txt&rel=${e("../escape")}", "1".toByteArray()))
        assertFalse(File(tmp.root, "escape").exists())
    }

    @Test fun listingShowsFilesAndFoldersWithCounts() {
        val body = get("/ls?k=$pin&p=${e(root.path)}").second
        assertTrue(body.contains("hello.txt")); assertTrue(body.contains("Docs")); assertTrue(body.contains("1 مجلد")); assertTrue(body.contains("1 ملف")); assertTrue(body.contains("ZIP"))
    }
}
