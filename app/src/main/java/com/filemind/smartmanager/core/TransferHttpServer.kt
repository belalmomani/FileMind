package com.filemind.smartmanager.core

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * A tiny HTTP server (no library) so a computer's browser can browse the phone's storage, download files and upload files.
 * Every request needs the PIN shown on the phone (?k=...). It never deletes or overwrites anything, stays inside [roots],
 * and refuses Android/data and Android/obb. Plain java.net, so it can be tested on the JVM.
 */
class TransferHttpServer(private val roots: () -> List<File>, val pin: String) {
    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    @Volatile private var running = false
    private val fails = AtomicInteger(0)

    /** Starts listening on all interfaces (Wi-Fi, USB tethering...). [port] 0 = any free port. Returns the real port. */
    fun start(port: Int): Int {
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(port))
        server = s; running = true
        pool.execute { acceptLoop(s) }
        return s.localPort
    }

    fun stop() {
        running = false
        runCatching { server?.close() }
        pool.shutdownNow()
    }

    private fun acceptLoop(s: ServerSocket) {
        while (running) {
            val c = try { s.accept() } catch (e: IOException) { break }
            try { pool.execute { handle(c) } } catch (e: Exception) { runCatching { c.close() }; break }
        }
    }

    private class Req(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val body: InputStream)

    private fun readLine(inp: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = inp.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString()
            if (b != '\r'.code) { sb.append(b.toChar()); if (sb.length > 8192) return null }
        }
    }

    private fun parseQuery(q: String): Map<String, String> {
        val m = HashMap<String, String>()
        for (part in q.split('&')) {
            if (part.isEmpty()) continue
            val i = part.indexOf('=')
            val k = if (i >= 0) part.substring(0, i) else part
            val v = if (i >= 0) part.substring(i + 1) else ""
            m[URLDecoder.decode(k, "UTF-8")] = URLDecoder.decode(v, "UTF-8")
        }
        return m
    }

    private fun handle(sock: Socket) {
        try {
            sock.soTimeout = 60_000
            val inp = BufferedInputStream(sock.getInputStream(), 65536)
            val out = BufferedOutputStream(sock.getOutputStream(), 65536)
            val line = readLine(inp) ?: return
            val parts = line.split(' ')
            if (parts.size < 2) return
            val headers = HashMap<String, String>()
            while (true) {
                val h = readLine(inp) ?: return
                if (h.isEmpty()) break
                val i = h.indexOf(':')
                if (i > 0) headers[h.substring(0, i).trim().lowercase()] = h.substring(i + 1).trim()
            }
            val target = parts[1]; val qi = target.indexOf('?')
            val path = if (qi >= 0) target.substring(0, qi) else target
            val query = parseQuery(if (qi >= 0) target.substring(qi + 1) else "")
            route(Req(parts[0].uppercase(), path, query, headers, inp), out)
            out.flush()
        } catch (e: Exception) {
        } finally { runCatching { sock.close() } }
    }

    private fun pinOk(k: String) = MessageDigest.isEqual(k.toByteArray(Charsets.UTF_8), pin.toByteArray(Charsets.UTF_8))
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun send(out: OutputStream, code: Int, reason: String, type: String, body: ByteArray) {
        out.write(("HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
        out.write(body)
    }

    private fun page(out: OutputStream, code: Int, reason: String, title: String, body: String) {
        val html = "<!doctype html><html lang=\"ar\" dir=\"rtl\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<title>${esc(title)}</title><style>body{font-family:sans-serif;max-width:860px;margin:20px auto;padding:0 12px}a{color:#2e7d32;text-decoration:none}" +
            "li{padding:6px 0;border-bottom:1px solid #eee;list-style:none}.s{color:#777;font-size:.85em}button,input{font-size:1em;padding:6px}</style></head><body>$body</body></html>"
        send(out, code, reason, "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8))
    }

    private fun resolve(p: String): File? {
        val f = try { File(p).canonicalFile } catch (e: IOException) { return null }
        val ok = roots().any { rt ->
            val c = try { rt.canonicalFile } catch (e: IOException) { return@any false }
            f == c || f.path.startsWith(c.path + File.separator)
        }
        if (!ok) return null
        if (f.path.contains("/Android/data") || f.path.contains("/Android/obb")) return null
        return f
    }

    private fun route(r: Req, out: OutputStream) {
        if (fails.get() > 30) return page(out, 429, "Too Many Requests", "محظور", "<h2>كثرت المحاولات الخاطئة</h2><p>أوقف الخدمة من الهاتف وشغّلها من جديد.</p>")
        val k = r.query["k"]
        if (k == null || !pinOk(k)) {
            if (k != null) fails.incrementAndGet()
            val msg = if (k != null) "<p style=\"color:#c62828\">الرمز غير صحيح</p>" else ""
            return page(out, if (k != null) 401 else 200, if (k != null) "Unauthorized" else "OK", "FileMind",
                "<h2>FileMind — ملفات الهاتف</h2>$msg<p>اكتب الرمز الظاهر على شاشة الهاتف:</p>" +
                    "<form onsubmit=\"location.href='/ls?k='+encodeURIComponent(document.getElementById('k').value);return false\">" +
                    "<input id=\"k\" inputmode=\"numeric\" autofocus> <button>دخول</button></form>")
        }
        when (r.path) {
            "/", "/ls" -> listing(r, k, out)
            "/dl" -> download(r, out)
            "/zip" -> zipFolder(r, out)
            "/put" -> upload(r, out)
            else -> page(out, 404, "Not Found", "غير موجود", "<p>غير موجود</p>")
        }
    }

    private fun listing(r: Req, k: String, out: OutputStream) {
        val p = r.query["p"]
        if (p == null) {
            val items = roots().joinToString("") { "<li>📱 <a href=\"/ls?k=${enc(k)}&p=${enc(it.path)}\">${esc(it.path)}</a></li>" }
            return page(out, 200, "OK", "FileMind", "<h2>التخزين</h2><ul style=\"padding:0\">$items</ul>")
        }
        val dir = resolve(p) ?: return page(out, 403, "Forbidden", "ممنوع", "<p>هذا المسار غير مسموح.</p>")
        if (!dir.isDirectory) return page(out, 404, "Not Found", "غير موجود", "<p>المجلد غير موجود.</p>")
        val kids = dir.listFiles().orEmpty().filter { !it.name.startsWith(".") }
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() }).take(5000)
        val rootHit = roots().any { runCatching { it.canonicalFile == dir }.getOrDefault(false) }
        val up = if (rootHit) "/?k=${enc(k)}" else "/ls?k=${enc(k)}&p=${enc(dir.parentFile?.path ?: dir.path)}"
        val rows = kids.joinToString("") { c ->
            if (c.isDirectory) "<li>📁 <a href=\"/ls?k=${enc(k)}&p=${enc(c.path)}\">${esc(c.name)}</a> <a class=\"s\" href=\"/zip?k=${enc(k)}&p=${enc(c.path)}\">⬇ ZIP</a></li>"
            else "<li>📄 <a href=\"/dl?k=${enc(k)}&p=${enc(c.path)}\">${esc(c.name)}</a> <span class=\"s\">${c.length() / 1024} KB</span></li>"
        }
        val kq = enc(k); val pq = enc(dir.path)
        val folders = kids.count { it.isDirectory }; val filesN = kids.size - folders
        val script = """<script>
async function send(f,rel){const r=await fetch('/put?k=$kq&p=$pq&name='+encodeURIComponent(f.name)+'&rel='+encodeURIComponent(rel),{method:'PUT',body:f});return await r.text();}
async function up(){const st=document.getElementById('st');const fs=document.getElementById('f').files;let i=0;for(const f of fs){i++;st.textContent='رفع '+i+'/'+fs.length+' : '+f.name+'…';st.textContent=await send(f,'');}location.reload();}
async function upDir(){const st=document.getElementById('st');const fs=document.getElementById('fd').files;let i=0;for(const f of fs){i++;const p=(f.webkitRelativePath||f.name).split('/');p.pop();st.textContent='رفع مجلد '+i+'/'+fs.length+'…';await send(f,p.join('/'));}st.textContent='تم رفع '+fs.length+' ملف';location.reload();}
if(!('webkitdirectory' in document.createElement('input'))){const d=document.getElementById('fd');d.disabled=true;document.getElementById('st').textContent='هذا المتصفح لا يدعم رفع المجلدات؛ استخدم Chrome أو Edge على الكمبيوتر (الهواتف لا تدعمه).';}
</script>"""
        page(out, 200, "OK", dir.name,
            "<p><a href=\"$up\">⬆ أعلى</a> &nbsp; <a href=\"/zip?k=${enc(k)}&p=${enc(dir.path)}\">⬇ تنزيل هذا المجلد كاملاً (ZIP)</a></p><h2>${esc(dir.path)}</h2>" +
                "<p class=\"s\">$folders مجلد · $filesN ملف" + (if (kids.size >= 5000) " (عُرض أول 5000)" else "") + "</p>" +
                "<p>رفع ملفات: <input type=\"file\" id=\"f\" multiple> <button onclick=\"up()\">رفع</button></p>" +
                "<p>رفع مجلد كامل: <input type=\"file\" id=\"fd\" webkitdirectory multiple> <button onclick=\"upDir()\">رفع المجلد</button> <span id=\"st\"></span></p>" +
                "<ul style=\"padding:0\">$rows</ul>" + script)
    }

    private fun download(r: Req, out: OutputStream) {
        val f = r.query["p"]?.let { resolve(it) }
        if (f == null || !f.isFile) return page(out, 404, "Not Found", "غير موجود", "<p>الملف غير موجود.</p>")
        val name = URLEncoder.encode(f.name, "UTF-8").replace("+", "%20")
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${f.length()}\r\nContent-Disposition: attachment; filename*=UTF-8''$name\r\nConnection: close\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
        FileInputStream(f).use { it.copyTo(out, 64 * 1024) }
    }

    private fun zipFolder(r: Req, out: OutputStream) {
        val dir = r.query["p"]?.let { resolve(it) }
        if (dir == null || !dir.isDirectory) return page(out, 404, "Not Found", "غير موجود", "<p>المجلد غير موجود.</p>")
        val fname = URLEncoder.encode(dir.name.ifEmpty { "storage" } + ".zip", "UTF-8").replace("+", "%20")
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Disposition: attachment; filename*=UTF-8''$fname\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
        val zos = ZipOutputStream(out)
        zos.setLevel(1)
        val cut = dir.path.length + 1
        var count = 0
        fun walk(d: File) {
            for (c in d.listFiles().orEmpty()) {
                if (count >= 60_000) return
                if (c.path.contains("/Android/data") || c.path.contains("/Android/obb")) continue
                if (java.nio.file.Files.isSymbolicLink(c.toPath())) continue
                if (c.isDirectory) { walk(c); continue }
                if (!c.isFile || (c.name.startsWith(".") && c.name.endsWith(".part"))) continue
                try {
                    zos.putNextEntry(ZipEntry(c.path.substring(cut).replace(File.separatorChar, '/')).apply { time = c.lastModified() })
                    FileInputStream(c).use { it.copyTo(zos, 64 * 1024) }
                    zos.closeEntry(); count++
                } catch (e: java.io.FileNotFoundException) { runCatching { zos.closeEntry() } }   // unreadable file: skip it, keep the rest
            }
        }
        walk(dir)
        zos.finish()
    }

    private fun drain(r: Req) {
        var left = minOf(r.headers["content-length"]?.toLongOrNull() ?: 0L, 1_048_576L)
        val buf = ByteArray(8192)
        while (left > 0) { val n = r.body.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n < 0) break; left -= n }
    }

    private fun reject(r: Req, out: OutputStream, code: Int, reason: String, msg: String) { drain(r); page(out, code, reason, "FileMind", "<p>$msg</p>") }

    private fun upload(r: Req, out: OutputStream) {
        val dir = r.query["p"]?.let { resolve(it) }
        val name = r.query["name"]
        if (dir == null || !dir.isDirectory) return reject(r, out, 404, "Not Found", "المجلد غير موجود")
        if (name.isNullOrEmpty() || name == "." || name == ".." || name.contains('/') || name.contains('\\') || name.contains('\u0000'))
            return reject(r, out, 400, "Bad Request", "اسم الملف غير صالح")
        val len = r.headers["content-length"]?.toLongOrNull() ?: return reject(r, out, 411, "Length Required", "الحجم مطلوب")
        val relParts = (r.query["rel"] ?: "").split('/').filter { it.isNotEmpty() }
        if (relParts.any { it == "." || it == ".." || it.contains('\\') || it.contains('\u0000') }) return reject(r, out, 400, "Bad Request", "مسار المجلد غير صالح")
        val targetDir = relParts.fold(dir) { d, seg -> File(d, seg) }
        val inside = try { targetDir.canonicalPath.let { it == dir.canonicalPath || it.startsWith(dir.canonicalPath + File.separator) } } catch (e: IOException) { false }
        if (!inside) return reject(r, out, 403, "Forbidden", "هذا المسار غير مسموح")
        if (!targetDir.isDirectory && !targetDir.mkdirs()) return reject(r, out, 500, "Error", "تعذر إنشاء المجلد")
        val target = File(targetDir, name)
        if (target.exists()) return reject(r, out, 409, "Conflict", "الملف «${esc(name)}» موجود فلم يُكتب فوقه")
        val part = File(targetDir, ".$name.part")
        try {
            part.outputStream().use { o ->
                val buf = ByteArray(64 * 1024); var left = len
                while (left > 0) {
                    val n = r.body.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) throw IOException("انقطع الاتصال")
                    o.write(buf, 0, n); left -= n
                }
            }
            if (!part.renameTo(target)) throw IOException("تعذر حفظ الملف")
            send(out, 200, "OK", "text/plain; charset=utf-8", "تم رفع $name".toByteArray(Charsets.UTF_8))
        } catch (e: Exception) {
            part.delete()
            runCatching { send(out, 500, "Error", "text/plain; charset=utf-8", "فشل الرفع: ${e.message}".toByteArray(Charsets.UTF_8)) }
        }
    }
}
