package com.filemind.smartmanager

import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.filemind.smartmanager.ads.AdsManager
import com.filemind.smartmanager.core.AdSchedule
import com.filemind.smartmanager.core.*
import com.filemind.smartmanager.data.*
import com.filemind.smartmanager.data.db.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest

/** A file the user asked to open, waiting for (or past) the "open with" choice. */
class OpenRequest(val path: String, val name: String, val isImage: Boolean, val isVideo: Boolean = false)

/** A folder shown under "most used" on the Home screen: its normalized path and how many times it was entered. */
class UsedFolder(val path: String, val count: Int)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val settings = SettingsRepository(app)
    private val db = AppDatabase.get(app)

    val files = MutableStateFlow<List<FileEntry>>(emptyList())
    val scanning = MutableStateFlow(false)
    val failedFolders = MutableStateFlow<List<String>>(emptyList())
    val message = MutableStateFlow<String?>(null)
    val conflict = MutableStateFlow<UiConflict?>(null)
    val logs = db.logs().all().stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val crashReports = settings.crashReports.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    /** Crashlytics is opt-in. Safe when Firebase isn't configured (no google-services.json): the call is simply ignored. */
    private fun applyCrashReports(on: Boolean) {
        runCatching { com.google.firebase.crashlytics.FirebaseCrashlytics.getInstance().setCrashlyticsCollectionEnabled(on) }
    }
    fun setCrashReports(on: Boolean) = viewModelScope.launch { settings.setCrashReports(on); applyCrashReports(on) }

    val roots = settings.roots.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** Photo thumbnail size (dp) shared by every photo view: changes live while the slider moves, saved when the finger lifts. */
    val thumbDp = MutableStateFlow(96)
    val photoGrid = MutableStateFlow(false)
    /** Whether the user allowed "all files access" (Android 11+). Declared before the init blocks that read it. */
    val allFilesAccess = MutableStateFlow(false)
    fun setThumbDpLive(v: Int) { thumbDp.value = v.coerceIn(56, 2000) }
    fun setPhotoGrid(v: Boolean) { photoGrid.value = v; viewModelScope.launch { settings.setPhotoGrid(v) } }
    fun saveThumbDp() = viewModelScope.launch { settings.setPhotoThumbDp(thumbDp.value) }

    init {
        allFilesAccess.value = hasAllFiles()
        viewModelScope.launch { thumbDp.value = settings.photoThumbDp.first(); photoGrid.value = settings.photoGrid.first() }
        // Auto-purge of expired trash (only trashed items with a known deletion time; never anything else).
        viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(5000)
            runCatching { TrashStore.purge(getApplication<Application>().contentResolver, settings.roots.first(), settings.trashDays.first()) }
        }
        viewModelScope.launch { applyCrashReports(settings.crashReports.first()) }
        // Log retention: delete old log rows only (never files).
        viewModelScope.launch {
            val d = settings.logRetentionDays.first()
            if (d > 0) db.logs().deleteOlderThan(System.currentTimeMillis() - d * 86_400_000L)
        }
    }

    private var pending: CompletableDeferred<Pair<ConflictDecision, Boolean>>? = null
    private var applyAll: ConflictDecision? = null

    private var scanJob: Job? = null
    private var scanAgain = false

    /**
     * One scan at a time (two parallel scans of a big storage doubled the memory use and killed the app). A request that arrives
     * while a scan runs is remembered and runs right after. Any failure, even OutOfMemoryError, is reported instead of crashing.
     */
    fun rescan(): Job {
        val running = scanJob
        if (running != null && running.isActive) { scanAgain = true; return running }
        return viewModelScope.launch {
            try {
                do { scanAgain = false; scanOnce() } while (scanAgain)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Throwable) {
                scanning.value = false
                message.value = "تعذر إكمال الفحص (${e.javaClass.simpleName}). أعد المحاولة؛ وإن تكرر فأرسل لي التقرير من شاشة الأعطال."
            }
        }.also { scanJob = it }
    }

    /** What the scan is doing right now, shown next to the "Rescan" button. */
    val scanStatus = MutableStateFlow("")
    /** e.g. "آخر فحص: 4.2 ث · 412000 ملف · مجلدات قُرئت 85 من 9100": lets you (and me) judge the speed with real numbers. */
    val scanSummary = MutableStateFlow("")
    private var deepNext = false
    /** True while the saved index in the database equals [files]; when false the next scan rewrites the whole table instead of only the differences. */
    private var indexInDb = true

    /** Rows to write and paths to remove so that the saved index becomes [all] (first = changed or new, second = removed). */
    private fun computeDiff(previous: List<FileEntry>, all: List<FileEntry>): Pair<List<IndexedFile>, List<String>> {
        val prevMap = HashMap<String, FileEntry>(previous.size * 2)
        for (p in previous) prevMap[p.path] = p
        val seen = HashSet<String>(all.size * 2)
        val changed = ArrayList<IndexedFile>()
        for (e in all) {
            seen += e.path
            val p = prevMap[e.path]
            if (p == null || p.size != e.size || p.modifiedMs != e.modifiedMs || p.exifDateMs != e.exifDateMs || p.parent != e.parent)
                changed += IndexedFile(e.path, e.name, e.size, e.modifiedMs, e.exifDateMs, e.parent)
        }
        val removed = ArrayList<String>()
        for (p in previous) if (p.path !in seen) removed += p.path
        return changed to removed
    }

    /** A full walk of every folder (ignores the folder-time cache). Needed only for files edited in place, which keep their old size otherwise. */
    fun deepRescan(): Job { deepNext = true; return rescan() }

    private suspend fun scanOnce() {
        scanning.value = true
        scanStatus.value = "جارٍ قراءة قاعدة الوسائط…"
        recordStorage()
        val deep = deepNext; deepNext = false
        val t0 = System.currentTimeMillis()
        var fsStats = ""
        val previous = files.value
        val app = getApplication<Application>()
        var lastShown = 0
        val (all, failed, empties) = withContext(Dispatchers.IO) {
            val cr = app.contentResolver
            val acc = ArrayList<FileEntry>(); val fail = ArrayList<String>()
            MediaScanner(cr).scan().let { acc += it.files; fail += it.failedFolders }
            roots.value.forEach { r -> SafScanner(cr).scan(Uri.parse(r)).let { acc += it.files; fail += it.failedFolders } }
            // First run: show what MediaStore found at once (seconds) instead of waiting for the whole storage walk.
            if (previous.isEmpty() && acc.isNotEmpty()) files.value = dedupeAcrossSources(ArrayList(acc))
            // With "all files access": also walk the real storage for what MediaStore hides (documents, APK, archives, hidden files, empty folders).
            var empty: List<String> = emptyList()
            if (hasAllFiles()) {
                scanStatus.value = "جارٍ مسح المجلدات…"
                runCatching {
                    FsScanner.scan(previous = previous, cacheFile = java.io.File(app.filesDir, "fs_dirs.cache"), forceFull = deep,
                        onProgress = { n -> if (n - lastShown >= 3000) { lastShown = n; scanStatus.value = "جارٍ مسح المجلدات… $n ملف" } })
                }.getOrNull()?.let {
                    acc += it.files; empty = it.emptyDirs
                    fsStats = " · مجلدات قُرئت ${it.listedDirs} من ${it.listedDirs + it.reusedDirs}" + if (deep) " (فحص عميق)" else ""
                }
            }
            scanStatus.value = "جارٍ الترتيب…"
            Triple(dedupeAcrossSources(acc), fail, empty)
        }
        // A re-scan that found nothing new used to replace the whole list anyway, which re-ran every Home computation (folder tree, WhatsApp, suggestions...).
        val diff = if (previous.isEmpty()) null else withContext(Dispatchers.Default) { computeDiff(previous, all) }
        val unchanged = diff != null && diff.first.isEmpty() && diff.second.isEmpty()
        if (!unchanged) files.value = all
        failedFolders.value = failed; emptyDirs.value = empties.toSet()
        if (failed.isNotEmpty()) indexInDb = false
        scanning.value = false; scanStatus.value = ""
        scanSummary.value = "آخر فحص: " + "%.1f".format(java.util.Locale.US, (System.currentTimeMillis() - t0) / 1000.0) + " ث · ${all.size} ملف" + fsStats
        if (failed.isEmpty()) withContext(Dispatchers.IO) {
            runCatching {
                if (previous.isEmpty() || !indexInDb) {
                    db.index().replaceAllChunks(all.asSequence().map { IndexedFile(it.path, it.name, it.size, it.modifiedMs, it.exifDateMs, it.parent) }.chunked(2000))
                } else if (diff != null && (diff.first.isNotEmpty() || diff.second.isNotEmpty())) {
                    // Only the differences: on a normal re-scan that is a few hundred rows instead of 400,000.
                    db.index().applyDiff(diff.second, diff.first)
                }
                settings.setIndexTime(System.currentTimeMillis())
                indexInDb = true
            }
        }
    }

    val indexTime = settings.indexTime.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val cacheLoaded = CompletableDeferred<Unit>()

    init {
        // Show the cached index instantly; it is refreshed in the background only when it is old (see rescanIfStale), and never treated as truth.
        viewModelScope.launch {
            try {
                // Both the query AND the conversion of ~400k rows happen off the main thread (the conversion used to freeze the first screen).
                val cached = withContext(Dispatchers.IO) {
                    runCatching { db.index().all().map { FileEntry(it.path, it.name, it.size, it.modifiedMs, it.exifDateMs, parent = it.parent) } }.getOrDefault(emptyList())
                }
                if (cached.isNotEmpty() && files.value.isEmpty()) files.value = cached
            } finally { cacheLoaded.complete(Unit) }
        }
    }

    /**
     * Home used to rescan the WHOLE storage every time it appeared (each launch and each return from another screen), which kept the CPU, memory and
     * disk busy for minutes on a big phone. Now the saved index is trusted for [maxAgeMs]; the "Rescan" button and file changes still refresh it.
     */
    fun rescanIfStale(maxAgeMs: Long = 15 * 60_000L) = viewModelScope.launch {
        cacheLoaded.await()
        val t = settings.indexTime.first()
        val fresh = t != null && t > 0 && System.currentTimeMillis() - t < maxAgeMs
        if (files.value.isEmpty() || !fresh) rescan()
    }

    fun clearIndexAndRescan() = viewModelScope.launch {
        withContext(Dispatchers.IO) { runCatching { db.index().clear(); settings.setIndexTime(0) } }
        files.value = emptyList(); deepNext = true; rescan()
    }

    fun addRoot(uri: Uri) = viewModelScope.launch { settings.addRoot(uri.toString()); rescan() }
    fun removeRoot(uri: String) = viewModelScope.launch { settings.removeRoot(uri); rescan() }

    suspend fun loadFilter(key: String): FileFilter = db.filters().get(key)?.let { FileFilter.fromJson(it.json) } ?: FileFilter()
    fun saveFilter(key: String, f: FileFilter) = viewModelScope.launch { db.filters().put(SavedFilterEntity(key, key, f.toJson())) }
    fun resetFilter(key: String) = viewModelScope.launch { db.filters().reset(key) }

    val namedFilters = db.namedFilters().all().stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    /** Same name overwrites = edit. */
    fun saveNamedFilter(name: String, f: FileFilter) = viewModelScope.launch { db.namedFilters().put(NamedFilter(name, f.toJson())) }
    fun deleteNamedFilter(n: NamedFilter) = viewModelScope.launch { db.namedFilters().delete(n) }

    fun answerConflict(d: ConflictDecision, all: Boolean) { pending?.complete(d to all) }

    private suspend fun ask(c: UiConflict): ConflictDecision {
        applyAll?.let { return it }
        val d = CompletableDeferred<Pair<ConflictDecision, Boolean>>()
        pending = d; conflict.value = c
        val (dec, all) = d.await()
        conflict.value = null
        if (all) applyAll = dec
        return dec
    }

    // ---- Journaled bulk operations: every item is stored first, marked done one by one, resumable after interruption ----
    val pendingOps = db.pending().remainingByOp().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val opProgress = MutableStateFlow<String?>(null)
    @Volatile private var stopRequested = false
    /** Cooperative stop: finishes the current file, leaves the rest pending so it can be resumed. */
    fun stopOp() { stopRequested = true; message.value = "جارٍ الإيقاف بعد الملف الحالي…" }

    private suspend fun createOp(kind: String, destTree: Uri, items: List<Pair<FileEntry, String>>): Long {
        val id = db.pending().insertOp(PendingOp(kind = kind, destTree = destTree.toString(), createdMs = System.currentTimeMillis()))
        db.pending().insertItems(items.map { (e, dir) -> PendingItem(opId = id, path = e.path, name = e.name, size = e.size, modifiedMs = e.modifiedMs, parent = e.parent, destDir = dir) })
        return id
    }

    private suspend fun executePending(opId: Long) {
        val op = db.pending().op(opId) ?: return
        val items = db.pending().remaining(opId)
        val total = db.pending().total(opId)
        applyAll = null; stopRequested = false; AdsManager.fileOperationInProgress = true
        var done = total - items.size
        opProgress.value = "$done/$total"; message.value = null
        val backup = settings.backupOnReplace.first()
        BackgroundOps.uiRunning = true
        val stats = try {
            withContext(Dispatchers.IO) {
                PendingRunner.run(getApplication(), db, opId, backup, ::ask, { stopRequested }) { d, t -> opProgress.value = "$d/$t" }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { message.value = "توقفت العملية بخطأ: ${e.message}"; IntArray(3)
        } finally { BackgroundOps.uiRunning = false; AdsManager.fileOperationInProgress = false; opProgress.value = null }
        val remaining = db.pending().remaining(opId).size
        if (remaining == 0) { db.pending().deleteItems(opId); db.pending().deleteOp(opId) }
        AdsManager.fileOperationInProgress = false; opProgress.value = null
        message.value = "اكتمل: ${stats[0]} ناجح، ${stats[1]} متجاوَز، ${stats[2]} فشل" + if (remaining > 0) " — بقي $remaining ملف (يمكن الاستكمال من الشاشة الرئيسية)" + (if (stopRequested) " — أُوقفت بطلبك" else "") else ""
        rescan()
    }

    fun transfer(sources: List<FileEntry>, destTree: Uri, move: Boolean, onDone: () -> Unit) = viewModelScope.launch {
        val id = createOp(if (move) "MOVE" else "COPY", destTree, sources.map { it to "" })
        executePending(id); onDone()
    }

    /** Copy/move of files AND folders from the browser. Folders are expanded to their files first; nothing is started if any folder can't be read. */
    fun transferWithFolders(srcTree: Uri, files: List<BItem>, folders: List<BItem>, parentLabel: String, destTree: Uri, move: Boolean, onDone: () -> Unit) = viewModelScope.launch {
        val cr = getApplication<Application>().contentResolver
        val destRoot = android.provider.DocumentsContract.getTreeDocumentId(destTree)
        if (folders.any { FolderGuard.isSameOrInside(destRoot, it.docId) }) { message.value = "لا يمكن نسخ/نقل مجلد إلى نفسه أو إلى مجلد فرعي منه"; return@launch }
        message.value = "جارٍ تحليل المجلدات…"
        val walks = withContext(Dispatchers.IO) { folders.map { f -> FolderLister.walk(cr, srcTree, f.docId, f.name) } }
        val failed = walks.sumOf { it.failed.size }
        if (failed > 0) { message.value = "تعذر قراءة $failed مجلد داخل المحدد؛ أُلغيت العملية حفاظاً على ملفاتك"; return@launch }
        withContext(Dispatchers.IO) { walks.forEach { w -> w.emptyDirs.forEach { d -> runCatching { SafOps.ensureFolder(cr, destTree, d.split('/')) } } } }
        val items = ArrayList<Pair<FileEntry, String>>()
        files.forEach { items += FileEntry(it.uri, it.name, it.size, it.modified, parent = parentLabel) to "" }
        walks.forEach { w -> w.files.forEach { (b, rel) -> items += FileEntry(b.uri, b.name, b.size, b.modified, parent = rel) to rel } }
        if (items.isEmpty()) { message.value = "لا توجد ملفات للمعالجة (أُنشئت بنية المجلدات الفارغة فقط)"; onDone(); return@launch }
        val id = createOp(if (move) "MOVE" else "COPY", destTree, items)
        executePending(id)
        if (move) withContext(Dispatchers.IO) { folders.forEach { SafOps.removeEmptyTree(cr, srcTree, it.docId) } }
        onDone()
    }

    /**
     * Creates a NEW zip (never overwrites; name made unique) in [destTree] from the selected files/folders.
     * All-or-nothing: any unreadable file, write failure, stop request or failed verification deletes the partial zip.
     */
    fun zipSelection(srcTree: Uri, files: List<BItem>, folders: List<BItem>, destTree: Uri, zipName: String, onDone: () -> Unit) = viewModelScope.launch {
        if (BackgroundOps.running.value) { message.value = "تعمل عملية في الخلفية الآن؛ انتظر انتهاءها"; return@launch }
        val cr = getApplication<Application>().contentResolver
        val destRoot = android.provider.DocumentsContract.getTreeDocumentId(destTree)
        message.value = "جارٍ تحليل المحدد…"
        val walks = withContext(Dispatchers.IO) { folders.map { f -> FolderLister.walk(cr, srcTree, f.docId, f.name) } }
        if (walks.sumOf { it.failed.size } > 0) { message.value = "تعذر قراءة مجلد داخل المحدد؛ أُلغي الضغط حفاظاً على الدقة"; return@launch }
        class Src(val name: String, val item: BItem?)
        val raw = ArrayList<Src>()
        files.forEach { raw += Src(it.name, it) }
        walks.forEach { w ->
            w.emptyDirs.forEach { raw += Src("$it/", null) }
            w.files.forEach { (b, rel) -> raw += Src("$rel/${b.name}", b) }
        }
        if (raw.isEmpty()) { message.value = "لا يوجد ما يُضغط"; return@launch }
        val names = ZipMaker.uniqueNames(raw.map { it.name.replace('\\', '_') })
        val entries = raw.mapIndexed { i, s ->
            val b = s.item
            ZipMaker.Entry(names[i], b == null, b?.modified) { b?.let { x -> cr.openInputStream(Uri.parse(x.uri)) } }
        }
        val total = entries.count { !it.isDir }
        // New, unique file name at the destination root.
        val base = zipName.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").removeSuffix(".zip").ifBlank { "archive" }
        var finalName = "$base.zip"; var k = 2
        while (withContext(Dispatchers.IO) { SafOps.childExists(cr, destTree, destRoot, finalName) }) finalName = "$base ($k).zip".also { k++ }

        stopRequested = false; AdsManager.fileOperationInProgress = true; BackgroundOps.uiRunning = true
        opProgress.value = "0/$total"; message.value = null
        var target: Uri? = null
        val result = try { withContext(Dispatchers.IO) {
            target = SafOps.createFile(cr, destTree, destRoot, finalName)
            val t = target ?: return@withContext ZipMaker.Outcome(0, "تعذر إنشاء ملف الأرشيف في الوجهة (تحقق من صلاحية الكتابة)", false)
            val os = (try { cr.openOutputStream(t, "w") } catch (e: Exception) { null })
                ?: return@withContext ZipMaker.Outcome(0, "تعذر فتح الوجهة للكتابة", false)
            os.buffered().use { ZipMaker.write(entries, it, { stopRequested }) { d, n -> opProgress.value = "$d/$n" } }
        } } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { ZipMaker.Outcome(0, "فشل: ${e.message}", false) }
        var ok = result.error == null && !result.stopped
        var reason: String? = result.error ?: if (result.stopped) "أُوقف بطلبك" else null
        if (ok) {
            val listing = withContext(Dispatchers.IO) { runCatching { cr.openInputStream(target!!)?.use { ZipLab.list(it) } }.getOrNull() }
            if (listing == null || listing.error != null || listing.items.size != entries.size) { ok = false; reason = "فشل التحقق من الأرشيف بعد إنشائه" }
        }
        if (!ok) target?.let { u -> withContext(Dispatchers.IO) { runCatching { android.provider.DocumentsContract.deleteDocument(cr, u) } } }
        db.logs().insert(OperationLog(type = "ضغط", timeMs = System.currentTimeMillis(), oldName = "$total ملف", newName = finalName, oldPath = srcTree.toString(),
            newPath = if (ok) target.toString() else "", size = 0, status = if (ok) "DONE" else "FAILED", reason = reason))
        AdsManager.fileOperationInProgress = false; BackgroundOps.uiRunning = false; opProgress.value = null
        message.value = if (ok) "تم إنشاء $finalName ($total ملف) وتم التحقق منه" else "لم يُنشأ الأرشيف: $reason (لا يُترك ملف ناقص)"
        rescan(); onDone()
    }

    fun resumeOp(id: Long) = viewModelScope.launch { if (BackgroundOps.running.value) message.value = "تعمل عملية في الخلفية الآن؛ انتظر انتهاءها أو أوقفها من الإشعار" else executePending(id) }
    fun discardOp(id: Long) = viewModelScope.launch { db.pending().deleteItems(id); db.pending().deleteOp(id) }

    /** Logs the outcome of a delete performed by the UI layer (MediaStore delete request or SAF delete). */
    /** A message that is always visible (the in-screen text can be hidden or unchanged); used for results of destructive actions. */
    private fun toast(text: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(getApplication(), text, android.widget.Toast.LENGTH_LONG).show() }
    }

    /** Removes deleted files from the in-memory list and the cached index at once, instead of waiting for a full rescan of the storage. */
    fun removeFromIndex(entries: List<FileEntry>) {
        if (entries.isEmpty()) return
        val gone = entries.mapTo(HashSet()) { it.path }
        files.value = files.value.filterNot { it.path in gone }
        viewModelScope.launch(Dispatchers.IO) { runCatching { gone.toList().chunked(500).forEach { db.index().deleteByPaths(it) } } }
    }

    fun logDelete(entries: List<FileEntry>, ok: Boolean, reason: String? = null) = viewModelScope.launch {
        val now = System.currentTimeMillis()
        entries.forEach { e -> db.logs().insert(OperationLog(type = "حذف", timeMs = now, oldName = e.name, newName = "", oldPath = e.path, newPath = "", size = e.size, status = if (ok) "DONE" else "FAILED", reason = reason)) }
        if (ok) {
            removeFromIndex(entries)
            val total = entries.sumOf { it.size }
            val text = "تم حذف ${entries.size} ملف (" + android.text.format.Formatter.formatFileSize(getApplication(), total) + ")"
            message.value = text; toast(text)
        } else {
            val text = "تعذر حذف ${entries.size} ملف" + (reason?.let { ": " + it.take(180) } ?: "")
            toast(text)
        }
    }

    // ---- Color explorer: low-resolution color analysis of photos, resumable through an on-disk cache ----
    val colorIndex = kotlinx.coroutines.flow.MutableStateFlow<Map<String, ColorProfile>>(emptyMap())
    val colorProgress = kotlinx.coroutines.flow.MutableStateFlow<Pair<Int, Int>?>(null)
    private var colorJob: Job? = null

    fun stopColorAnalysis() { colorJob?.cancel() }

    fun analyzeColors(photos: List<WallPhoto>) {
        if (colorJob?.isActive == true) return
        colorJob = viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>(); val cr = app.contentResolver
            val cache = ColorCache.load(app)
            fun sig(p: WallPhoto) = p.dateMs?.toString() ?: "-"
            val found = HashMap<String, ColorProfile>()
            for (p in photos) cache[p.path]?.let { (s, pr) -> if (s == sig(p)) found[p.path] = pr }
            colorIndex.value = HashMap(found)
            val todo = photos.filter { it.path !in found }
            val total = photos.size
            var done = total - todo.size
            colorProgress.value = done to total
            val permits = Semaphore(2)
            try {
                kotlinx.coroutines.coroutineScope {
                    todo.map { p ->
                        async {
                            permits.withPermit {
                                ensureActive()
                                val pr = runCatching { ColorWork.profileOf(cr, p.path) }.getOrNull()
                                synchronized(found) {
                                    if (pr != null) { found[p.path] = pr; cache[p.path] = sig(p) to pr }
                                    done++
                                }
                                if (done % 25 == 0) { colorIndex.value = synchronized(found) { HashMap(found) }; colorProgress.value = done to total }
                            }
                        }
                    }.forEach { it.await() }
                }
            } finally {
                kotlinx.coroutines.withContext(NonCancellable) {
                    colorIndex.value = synchronized(found) { HashMap(found) }
                    colorProgress.value = null
                    ColorCache.save(app, cache)
                }
            }
        }
    }

    // ---- Photo map (opt-in): reads photo location metadata ON DEVICE only; resumable through a private cache ----
    val geoIndex = kotlinx.coroutines.flow.MutableStateFlow<Map<String, GeoResult>>(emptyMap())
    val geoProgress = kotlinx.coroutines.flow.MutableStateFlow<Pair<Int, Int>?>(null)
    private var geoJob: Job? = null

    fun stopGeoAnalysis() { geoJob?.cancel() }

    fun analyzeGeo(photos: List<WallPhoto>) {
        if (geoJob?.isActive == true) return
        geoJob = viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>(); val cr = app.contentResolver
            val cache = GeoCache.load(app)
            fun sig(p: WallPhoto) = p.dateMs?.toString() ?: "-"
            val found = HashMap<String, GeoResult>()
            for (p in photos) cache[p.path]?.let { (s, r) -> if (s == sig(p)) found[p.path] = r }
            geoIndex.value = HashMap(found)
            val todo = photos.filter { it.path !in found }
            val total = photos.size
            var done = total - todo.size
            geoProgress.value = done to total
            val permits = Semaphore(3)
            try {
                kotlinx.coroutines.coroutineScope {
                    todo.map { p ->
                        async {
                            permits.withPermit {
                                ensureActive()
                                val r = GeoReader.read(cr, p.path)    // null = unreadable (never cached, never reported as "no location")
                                synchronized(found) {
                                    if (r != null) { found[p.path] = r; cache[p.path] = sig(p) to r }
                                    done++
                                }
                                if (done % 25 == 0) { geoIndex.value = synchronized(found) { HashMap(found) }; geoProgress.value = done to total }
                            }
                        }
                    }.forEach { it.await() }
                }
            } finally {
                kotlinx.coroutines.withContext(NonCancellable) {
                    geoIndex.value = synchronized(found) { HashMap(found) }
                    geoProgress.value = null
                    GeoCache.save(app, cache)
                }
            }
        }
    }

    /** Turns the photo map off AND deletes every stored location. */
    fun disablePhotoMap() = viewModelScope.launch {
        geoJob?.cancelAndJoin()   // wait: its finally block saves the cache and would otherwise re-create the data we delete below
        settings.setPhotoMapEnabled(false)
        withContext(Dispatchers.IO) { GeoCache.clear(getApplication<Application>()) }
        geoIndex.value = emptyMap()
        message.value = "أُوقفت خريطة الصور وحُذفت بيانات الموقع المخزنة"
    }

    // ---- Opening files: one place decides between the built-in viewer, the system "open with" chooser, the default app and the system explorer ----
    val openRequest = MutableStateFlow<OpenRequest?>(null)
    val viewerImage = MutableStateFlow<OpenRequest?>(null)
    val viewerVideo = MutableStateFlow<OpenRequest?>(null)
    val storageForecast = MutableStateFlow<StorageForecast.Result?>(null)
    /** Set when a delete failed only because Android forbids it without "all files access"; MainActivity then offers to open that setting. */
    val needAllFilesForDelete = MutableStateFlow(false)

    val blurPaths = MutableStateFlow<Set<String>>(emptySet())
    val blurProgress = MutableStateFlow<String?>(null)
    private var blurJob: Job? = null

    /** Scores the newest 2500 photos for sharpness (on this device only). Slow but cancellable by leaving; results feed the "blurry photos" review list. */
    fun scanBlurry() {
        if (blurJob?.isActive == true) return
        blurJob = viewModelScope.launch {
            val cr = getApplication<Application>().contentResolver
            val imgs = files.value.filter { it.type == FileType.IMAGE && it.size > 20_000 && !it.isHidden }.sortedByDescending { it.modifiedMs ?: 0L }.take(2500)
            val found = HashSet<String>()
            try {
                withContext(Dispatchers.Default) {
                    for ((i, e) in imgs.withIndex()) {
                        if (i % 25 == 0) { blurProgress.value = "جارٍ الفحص $i/${imgs.size}…"; ensureActive() }
                        val sc = PhotoQuality.blurScore(cr, Uri.parse(e.path)) ?: continue
                        if (sc < BlurDetector.BLURRY_BELOW) found += e.path
                    }
                }
                blurPaths.value = found
                blurProgress.value = "اكتمل: ${found.size} صورة مشوّشة محتملة من ${imgs.size}"
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Throwable) { blurProgress.value = "تعذر إكمال الفحص (${e.javaClass.simpleName})" }
        }
    }

    /** Notes today's used storage (one point per day) and refreshes the forecast. Failures are ignored: this is only a hint. */
    private suspend fun recordStorage() {
        try {
            val st = android.os.StatFs(android.os.Environment.getExternalStorageDirectory().path)
            val free = st.availableBytes; val used = st.blockCountLong * st.blockSizeLong - free
            val tz = java.util.TimeZone.getDefault(); val now = System.currentTimeMillis()
            val day = ((now + tz.getOffset(now)) / 86_400_000L).toInt()
            val pts = StorageForecast.record(StorageForecast.parse(settings.storageHistory.first()), day, used)
            settings.setStorageHistory(StorageForecast.encode(pts))
            storageForecast.value = StorageForecast.forecast(pts, free)
        } catch (e: Exception) { }
    }

    private fun displayNameOf(path: String): String? = runCatching {
        getApplication<Application>().contentResolver.query(Uri.parse(path), arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    /** Every "open a file" in the app goes through here: counts the open, then either asks "open with…" or follows the remembered choice. */
    fun requestOpen(path: String) {
        viewModelScope.launch {
            val name = withContext(Dispatchers.IO) { displayNameOf(path) } ?: Uri.decode(path.substringAfterLast('/')).substringAfterLast(':')
            val req = OpenRequest(path, name, OpenPolicy.isImageName(name), OpenPolicy.isVideoName(name))
            val action = OpenPolicy.decide(OpenMode.fromName(settings.openMode.first()), req.isImage, req.isVideo)
            if (action == null) openRequest.value = req else perform(action, req, false)
        }
    }

    /** At most 3 ads per day, one per time window, only when idle (see core/AdSchedule). */
    private var lastDebugAdMs = 0L

    fun maybeShowAd(activity: android.app.Activity, dwellMs: Long = Long.MAX_VALUE) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            if (!AdsManager.canShowAds() || opProgress.value != null || conflict.value != null) return@launch
            if (BuildConfig.DEBUG) {
                // Test builds only: no daily cap or time windows, so the TEST ad can be checked easily (still needs a real use of a screen, and 2 minutes between ads).
                if (dwellMs < AdSchedule.MIN_DWELL_MS || now - lastDebugAdMs < 120_000L) return@launch
                lastDebugAdMs = now
                AdsManager.showInterstitial(activity)
                return@launch
            }
            if (now - AdsManager.appStartMs < AdSchedule.MIN_SESSION_MS) return@launch
            if (dwellMs < AdSchedule.MIN_DWELL_MS) return@launch
            val zone = java.util.TimeZone.getDefault()
            val st = AdSchedule.parse(settings.adState.first())
            if (!AdSchedule.canShow(now, zone, st)) return@launch
            settings.setAdState(AdSchedule.encode(AdSchedule.record(now, zone, st)))
            AdsManager.showInterstitial(activity)
        }
    }

    fun perform(action: OpenAction, req: OpenRequest, rememberChoice: Boolean) {
        openRequest.value = null
        if (rememberChoice) OpenPolicy.modeToRemember(action)?.let { m -> viewModelScope.launch { settings.setOpenMode(m.name) } }
        when (action) {
            OpenAction.INTERNAL -> if (req.isVideo) viewerVideo.value = req else viewerImage.value = req
            OpenAction.DEFAULT -> startView(req.path, chooser = false)
            OpenAction.CHOOSER -> startView(req.path, chooser = true)
            OpenAction.EXPLORER -> revealInExplorer(req.path)
        }
    }

    /** Other apps cannot read file: URIs; those go through our FileProvider. */
    private fun viewUri(path: String): Uri {
        val u = Uri.parse(path)
        if (u.scheme != "file") return u
        val app = getApplication<Application>()
        return androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".fileprovider", java.io.File(u.path!!))
    }

    private fun startView(path: String, chooser: Boolean) {
        val app = getApplication<Application>(); val uri = try { viewUri(path) } catch (e: Exception) { message.value = "تعذر فتح هذا الملف"; return }
        val mime = app.contentResolver.getType(uri)
            ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(path.substringAfterLast('.', "").lowercase()) ?: "*/*"
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val intent = if (chooser) android.content.Intent.createChooser(view, "فتح بواسطة") else view
        try { app.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (e: Exception) { message.value = "لا يوجد تطبيق لفتح هذا الملف" }
    }

    /** Best effort: asks the system file explorer to show the folder that holds the file. Not every device's explorer supports it. */
    private fun revealInExplorer(path: String) {
        val app = getApplication<Application>(); val uri = Uri.parse(path)
        val parent: Uri? = try {
            if (uri.scheme == "file") {
                val rel = java.io.File(uri.path!!).parent.orEmpty().removePrefix(android.os.Environment.getExternalStorageDirectory().absolutePath).trim('/')
                android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$rel")
            } else if (uri.authority == "media") {
                var rel: String? = null
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    app.contentResolver.query(uri, arrayOf(android.provider.MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use { c -> if (c.moveToFirst()) rel = c.getString(0) }
                }
                rel?.let { android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:" + it.trim('/')) }
            } else {
                val id = android.provider.DocumentsContract.getDocumentId(uri)
                android.provider.DocumentsContract.buildDocumentUri(uri.authority!!, TrashStore.parentDocId(id))
            }
        } catch (e: Exception) { null }
        if (parent == null) { message.value = "تعذر تحديد مجلد الملف"; return }
        try {
            app.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(parent, android.provider.DocumentsContract.Document.MIME_TYPE_DIR).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { message.value = "مستكشف النظام في هذا الجهاز لا يدعم فتح المجلد مباشرة" }
    }

    // ---- Most used FOLDERS: a local counter of folders entered from the Folders screen and the Browser ----
    val mostUsed = MutableStateFlow<List<UsedFolder>>(emptyList())
    private var usage: List<UsageEntry>? = null
    private val usageLock = kotlinx.coroutines.sync.Mutex()
    /** Set by the Home screen before opening Folders so it starts inside the chosen folder. */
    var foldersStartPath: String = ""

    private fun publishMostUsed(dirs: List<UsageEntry>) {
        mostUsed.value = UsageStats.top(dirs, 5).map { UsedFolder(it.path.removePrefix(UsageStats.DIR), it.count) }
    }

    /** Counts one visit to [path] (normalized folder path such as "Download/Film"). Old per-file counters from earlier versions are dropped here. */
    fun recordFolder(path: String) {
        if (path.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            usageLock.withLock {
                val app = getApplication<Application>()
                val dirs = (usage ?: UsageStore.load(app)).filter { it.path.startsWith(UsageStats.DIR) }
                val next = UsageStats.record(dirs, UsageStats.DIR + path, System.currentTimeMillis())
                usage = next; UsageStore.save(app, next)
                publishMostUsed(next)
            }
        }
    }

    fun refreshMostUsed() {
        viewModelScope.launch(Dispatchers.IO) {
            usageLock.withLock {
                val app = getApplication<Application>()
                val all = usage ?: UsageStore.load(app)
                val dirs = all.filter { it.path.startsWith(UsageStats.DIR) }
                if (dirs.size != all.size) UsageStore.save(app, dirs)   // forget the old per-file counters
                usage = dirs
                publishMostUsed(dirs)
            }
        }
    }

    fun clearUsage() = viewModelScope.launch(Dispatchers.IO) {
        usageLock.withLock { usage = emptyList(); UsageStore.clear(getApplication<Application>()); mostUsed.value = emptyList() }
        message.value = "مُسح سجل الأكثر استخداماً"
    }

    // ---- "All files access" (optional, Android 11+): lets the system show documents / APK / archives that it hides from normal apps ----
    /** Folders that hold no file anywhere (only known after a real directory walk, i.e. with all files access). */
    val emptyDirs = MutableStateFlow<Set<String>>(emptySet())
    private fun hasAllFiles(): Boolean = android.os.Build.VERSION.SDK_INT >= 30 && android.os.Environment.isExternalStorageManager()
    fun refreshAllFilesAccess() {
        val now = hasAllFiles(); val was = allFilesAccess.value
        allFilesAccess.value = now
        if (now && !was) rescan()   // permission just granted: the index must be read again to see the new files
    }

    /** Set by the file list just before opening the photo wall (plain field: read once when the wall opens). */
    var wallRequest: WallRequest? = null

    /**
     * Moves entries into the in-app trash when the trash is on AND a granted folder covers them. [onLeft] receives the entries that were NOT handled
     * (no covering folder, or trash off) so the caller can continue with the old flow. Entries whose trashing failed are NOT deleted: they stay and are reported.
     */
    fun deleteWithTrash(entries: List<FileEntry>, onLeft: (List<FileEntry>) -> Unit) = viewModelScope.launch {
        val days = settings.trashDays.first()
        if (days <= 0) { onLeft(entries); return@launch }
        val cr = getApplication<Application>().contentResolver
        val rootSet = roots.value
        val left = ArrayList<FileEntry>(); var moved = 0; var failed = 0
        val movedEntries = ArrayList<FileEntry>(); val trashFailures = ArrayList<String>()
        toast("جارٍ النقل إلى السلة… (الملفات الكبيرة تحتاج وقتاً)")
        val session = TrashStore.Session()
        withContext(Dispatchers.IO) {
            try {
                for (e in entries) {
                    val docId = TrashStore.docIdOf(e); val tree = docId?.let { TrashStore.rootFor(rootSet, it) }
                    if (docId == null || tree == null) { left += e; continue }
                    val ok = TrashStore.trash(cr, tree, docId, TrashStore.parentDocId(docId), e.name, e.size, false, session)
                    if (ok) { moved++; movedEntries += e } else failed++
                    logOp("سلة", e.name, "", e.path, "", ok, if (!ok) "تعذر النقل إلى السلة (لم يُحذف شيء)" else null)
                }
            } finally { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { TrashStore.flush(cr, session) } }
        }
        var leftover: List<FileEntry> = left
        var fileTrashed = 0
        if (hasAllFiles() && left.isNotEmpty()) {
            val still = ArrayList<FileEntry>()
            withContext(Dispatchers.IO) {
                for (e in left) {
                    val real = realPath(cr, e)
                    val root = real?.let { fileTrashRootFor(java.io.File(it)) }
                    if (real == null || root == null) { still += e; continue }   // cannot be trashed: continue with the permanent flow
                    val why = FileTrash.trashWithReason(root, java.io.File(real), System.currentTimeMillis())
                    val ok = why == null
                    if (ok) { moved++; fileTrashed++; movedEntries += e; runCatching { android.media.MediaScannerConnection.scanFile(getApplication(), arrayOf(real), null, null) } }
                    else { failed++; trashFailures += why!! }
                    logOp("سلة", e.name, "", e.path, "", ok, if (!ok) "تعذر النقل إلى السلة (لم يُحذف شيء): $why" else null)
                }
            }
            leftover = still
        }
        removeFromIndex(movedEntries)
        val parts = ArrayList<String>()
        if (moved > 0) parts += "نُقل $moved ملف إلى السلة (تُحذف نهائياً بعد $days يوماً)" + (if (fileTrashed > 0) " — ما نُقل من خارج المجلدات الممنوحة تجده في «الذاكرة ← 🗑️»" else "")
        if (failed > 0) parts += "تعذر نقل $failed ملف إلى السلة فبقي كما هو" + (trashFailures.firstOrNull()?.let { " — السبب: " + it.take(160) } ?: "")
        if (parts.isNotEmpty()) { message.value = parts.joinToString("، "); toast(parts.joinToString("، ")) }
        onLeft(leftover)
    }

    /** Splits MediaStore entries into (deletable through the system confirmation, everything else). Below Android 11 all go the old way. */
    fun splitMedia(entries: List<FileEntry>): Pair<List<FileEntry>, List<FileEntry>> {
        if (android.os.Build.VERSION.SDK_INT < 30) return entries to emptyList()
        val cr = getApplication<Application>().contentResolver
        val system = entries.filter { SafOps.isRealMedia(cr, Uri.parse(it.path)) }
        return system to (entries - system.toSet())
    }

    /** The generic "Files" URI is not accepted by the system delete request; rebuild it as the type-specific collection URI (image/audio/video) with the same id and volume. */
    private fun typedMediaUri(cr: android.content.ContentResolver, uri: Uri): Uri {
        val id = android.content.ContentUris.parseId(uri)
        val vol = uri.pathSegments.firstOrNull() ?: "external"
        val type = cr.query(uri, arrayOf("media_type"), null, null, null)?.use { if (it.moveToFirst()) it.getInt(0) else 0 } ?: 0
        val base = when (type) {
            1 -> android.provider.MediaStore.Images.Media.getContentUri(vol)
            2 -> android.provider.MediaStore.Audio.Media.getContentUri(vol)
            3 -> android.provider.MediaStore.Video.Media.getContentUri(vol)
            else -> return uri
        }
        return android.content.ContentUris.withAppendedId(base, id)
    }

    /**
     * Builds the system delete-confirmation for real media items (Android 11+). Returns null when the system refuses; in that case the
     * granted-folder route is tried, the outcome is logged, and the message shows the exact refusal reason.
     */
    fun buildDeleteRequest(entries: List<FileEntry>): android.content.IntentSender? {
        if (android.os.Build.VERSION.SDK_INT < 30) return null
        var ask = entries
        if (hasAllFiles()) {   // delete directly (the app already confirmed with the user); only what fails goes to the system dialog
            val cr0 = getApplication<Application>().contentResolver
            val done = entries.filter { directDelete(cr0, it) }
            if (done.isNotEmpty()) logDelete(done, true)
            ask = entries - done.toSet()
            if (ask.isEmpty()) return null
        }
        val cr = getApplication<Application>().contentResolver
        return try {
            android.provider.MediaStore.createDeleteRequest(cr, ask.map { typedMediaUri(cr, Uri.parse(it.path)) }).intentSender
        } catch (ex: Exception) {
            val detail = "${ex.javaClass.simpleName}: ${ex.message?.take(140)}"
            logDelete(ask, false, "رفض النظام طلب الحذف: $detail")
            deleteViaGrantedFolders(ask)
            message.value = (message.value ?: "تعذر الحذف عبر النظام") + " [$detail]"
            null
        }
    }

    /** Real file path of an index entry: the file: path itself, or the _data column of its MediaStore row. */
    private fun realPath(cr: android.content.ContentResolver, e: FileEntry): String? {
        if (e.path.startsWith("file:")) return Uri.parse(e.path).path
        return runCatching {
            cr.query(Uri.parse(e.path), arrayOf(android.provider.MediaStore.MediaColumns.DATA), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
    }

    /** Path rebuilt from RELATIVE_PATH + DISPLAY_NAME when the _data column is not available. */
    private fun derivedPath(cr: android.content.ContentResolver, e: FileEntry): String? = runCatching {
        val cols = arrayOf(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.provider.MediaStore.MediaColumns.DISPLAY_NAME, android.provider.MediaStore.MediaColumns.VOLUME_NAME)
        cr.query(Uri.parse(e.path), cols, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val rel = c.getString(0) ?: return@use null; val name = c.getString(1) ?: return@use null; val vol = c.getString(2) ?: "external_primary"
            val root = if (vol.startsWith("external_primary") || vol == "external") android.os.Environment.getExternalStorageDirectory().path else "/storage/" + vol
            root + "/" + rel.trim('/') + "/" + name
        }
    }.getOrNull()

    /**
     * Deletes the file itself (needs all-files access) and refreshes its MediaStore row. Returns null on success, otherwise the REAL reason
     * (so the message tells what is wrong instead of a generic "failed"). Falls back to deleting the MediaStore row.
     */
    private fun deleteReason(cr: android.content.ContentResolver, e: FileEntry): String? {
        val real = realPath(cr, e) ?: derivedPath(cr, e)
        var why = "تعذر تحديد مسار الملف على التخزين"
        if (real != null) {
            if (real.contains("/Android/data/") || real.contains("/Android/obb/")) {
                why = "الملف داخل بيانات تطبيق آخر (Android/data) وأندرويد 11+ يمنع كل التطبيقات من حذفه؛ احذفه من التطبيق الذي أنشأه. المسار: $real"
            } else try {
                java.nio.file.Files.deleteIfExists(java.io.File(real).toPath())
                runCatching { android.media.MediaScannerConnection.scanFile(getApplication(), arrayOf(real), null, null) }
                return null
            } catch (ex: Exception) {
                why = ex.javaClass.simpleName + ": " + ((ex as? java.nio.file.FileSystemException)?.reason ?: ex.message) + ". المسار: " + real
            }
        }
        if (!e.path.startsWith("file:") && runCatching { cr.delete(Uri.parse(e.path), null, null) > 0 }.getOrDefault(false)) return null
        return why
    }

    private fun directDelete(cr: android.content.ContentResolver, e: FileEntry): Boolean = deleteReason(cr, e) == null

    /** The recycle bin of the volume that holds [f] (inside the app's own external dir, so moving is a rename, not a copy). */
    private fun fileTrashRootFor(f: java.io.File): java.io.File? =
        getApplication<Application>().getExternalFilesDirs("trash").filterNotNull().firstOrNull { d ->
            val vol = d.path.substringBefore("/Android/data/")
            f.path.startsWith("$vol/") && !f.path.contains("/Android/data/")
        }

    /** Deletes files found by the real-storage walk (file: URIs). Needs "all files access"; failures are reported, never silent. */
    fun deleteLocal(entries: List<FileEntry>) {
        val cr = getApplication<Application>().contentResolver
        val ok = entries.filter { directDelete(cr, it) }
        if (ok.isNotEmpty()) logDelete(ok, true)
        val bad = entries - ok.toSet()
        if (bad.isNotEmpty()) {
            logDelete(bad, false, "تعذر الحذف (تحقق من إذن الوصول لكل الملفات)")
            message.value = "تعذر حذف ${bad.size} ملف؛ تحقق من إذن «الوصول لكل الملفات»"
        }
    }

    /** Deletes non-media MediaStore entries (subtitles, documents, unknown) through a granted folder. Logs both outcomes and reports what could not be deleted. */
    fun deleteViaGrantedFolders(entries: List<FileEntry>) {
        val cr = getApplication<Application>().contentResolver
        // With "all files access" the system lets us delete any file directly.
        var remaining = entries
        val failureReasons = HashMap<String, String>()
        if (hasAllFiles()) {
            val direct = entries.filter { e -> val r = deleteReason(cr, e); if (r != null) failureReasons[e.path] = r; r == null }
            if (direct.isNotEmpty()) logDelete(direct, true)
            remaining = entries - direct.toSet()
        }
        val done = remaining.filter { SafOps.deleteViaRoots(cr, roots.value, it) }
        val left = remaining - done.toSet()
        if (done.isNotEmpty()) logDelete(done, true)
        if (left.isNotEmpty()) {
            if (!hasAllFiles()) {
                logDelete(left, false, "يحتاج إذن الوصول إلى كل الملفات")
                message.value = "تعذر حذف ${left.size} ملف: يمنع النظام حذف هذا النوع من الملفات إلا بإذن «الوصول إلى كل الملفات»"
                needAllFilesForDelete.value = true
            } else {
                val why = failureReasons[left.first().path] ?: "سبب غير معروف"
                logDelete(left, false, "رفض الحذف رغم الإذن: $why")
                message.value = "تعذر حذف ${left.size} ملف رغم الإذن — السبب: $why"
            }
        }
    }

    fun clearLog() = viewModelScope.launch { db.logs().clear() }

    /**
     * The same physical file can appear via MediaStore, a granted folder AND the real-storage walk. Priority: granted folder, then MediaStore (content: URIs
     * work with every flow), then the walk (file: URIs) which is kept only for files nobody else reported.
     */
    private fun dedupeAcrossSources(all: List<FileEntry>): List<FileEntry> {
        // Compact 64-bit keys (not Triple/Pair objects). Every distinct folder string is normalised ONCE (it used to be a regex per file, several seconds on 400k files).
        val n = all.size
        val kind = ByteArray(n); val key = LongArray(n); val place = LongArray(n)
        val parentHash = HashMap<String, Int>()
        val saf = HashSet<Long>(); val safKeyPlaces = HashSet<Long>()
        val mediaKeys = HashSet<Long>(); val mediaPlaces = HashSet<Long>()
        for (i in 0 until n) {
            val e = all[i]
            val k = if (e.path.startsWith("content://media/")) 1 else if (e.path.startsWith("file:")) 2 else 0
            kind[i] = k.toByte()
            key[i] = (e.name.hashCode().toLong() * 1_000_003L + e.size) * 1_000_003L + (e.modifiedMs ?: -1L) / 1000
            place[i] = parentHash.getOrPut(e.parent) { FolderTree.normalize(e.parent).hashCode() }.toLong() * 1_000_003L + e.name.hashCode()
            when (k) {
                1 -> { mediaKeys += key[i]; mediaPlaces += place[i] }
                0 -> { saf += key[i]; safKeyPlaces += key[i] * 31 + place[i] }
            }
        }
        val out = ArrayList<FileEntry>(n)
        for (i in 0 until n) {
            val keep = when (kind[i].toInt()) {
                1 -> !(key[i] in saf && (key[i] * 31 + place[i]) in safKeyPlaces)
                2 -> key[i] !in saf && key[i] !in mediaKeys && place[i] !in mediaPlaces
                else -> true
            }
            if (keep) out += all[i]
        }
        return out
    }

    private suspend fun logResults(type: String, results: List<OpResult>) {
        val now = System.currentTimeMillis()
        results.forEach { r ->
            db.logs().insert(OperationLog(type = type, timeMs = now, oldName = r.entry.name, newName = r.entry.name,
                oldPath = r.entry.path, newPath = r.newPath, size = r.entry.size, status = r.status.name, reason = r.reason))
        }
        message.value = "اكتمل: ${results.count { it.status == TransferStatus.DONE }} ناجح، ${results.count { it.status == TransferStatus.SKIPPED }} متجاوَز، ${results.count { it.status == TransferStatus.FAILED }} فشل، ${results.count { it.status == TransferStatus.CANCELLED }} ملغى"
    }

    // ---- Duplicates (exact content only; never deletes by itself) ----
    val duplicates = MutableStateFlow<List<List<FileEntry>>?>(null)
    val dupProgress = MutableStateFlow<String?>(null)

    fun scanDuplicates() = viewModelScope.launch {
        dupProgress.value = "جارٍ الفحص…"
        val groups = withContext(Dispatchers.IO) {
            val cr = getApplication<Application>().contentResolver
            val out = ArrayList<List<FileEntry>>()
            files.value.filter { it.size > 0 }.groupBy { it.size }.filter { it.value.size > 1 }.values.forEach { same ->
                same.mapNotNull { e -> try { SafOps.sha256(cr, Uri.parse(e.path)) to e } catch (ex: Exception) { null } }
                    .groupBy({ it.first }, { it.second }).values.filter { it.size > 1 }.forEach { out += it }
            }
            out
        }
        duplicates.value = groups; dupProgress.value = null
    }

    // ---- Organizer execution (plan comes from the pure Organizer; files are MOVED only after user confirmation) ----
    fun runOrganize(plan: OrganizePlan, destTree: Uri, onDone: () -> Unit) = viewModelScope.launch {
        val id = createOp("ORGANIZE", destTree, plan.moves.map { it.entry to it.targetDir })
        executePending(id); onDone()
    }

    // ---- Bulk rename (SAF documents only) ----
    fun runRename(items: List<RenamePreview>, onDone: () -> Unit) = viewModelScope.launch {
        message.value = "جارٍ إعادة التسمية…"
        val results = withContext(Dispatchers.IO) {
            val cr = getApplication<Application>().contentResolver
            items.map { p ->
                val u = Uri.parse(p.entry.path)
                when {
                    u.authority == "media" -> OpResult(p.entry, TransferStatus.FAILED, "إعادة التسمية تدعم ملفات المجلدات المضافة فقط", "")
                    else -> SafOps.rename(cr, u, p.newName)?.let { OpResult(p.entry, TransferStatus.DONE, "${p.entry.name} ← ${p.newName}", it.toString()) }
                        ?: OpResult(p.entry, TransferStatus.FAILED, "رفض مزوّد التخزين إعادة التسمية", "")
                }
            }
        }
        val now = System.currentTimeMillis()
        results.zip(items).forEach { (r, p) ->
            db.logs().insert(OperationLog(type = "إعادة تسمية", timeMs = now, oldName = p.entry.name, newName = p.newName, oldPath = p.entry.path,
                newPath = r.newPath, size = p.entry.size, status = r.status.name, reason = if (r.status == TransferStatus.DONE) null else r.reason))
        }
        message.value = "اكتمل: ${results.count { it.status == TransferStatus.DONE }} ناجح، ${results.count { it.status == TransferStatus.FAILED }} فشل"
        onDone(); rescan()
    }

    // ---- Saved organize tasks ----
    val tasks = db.tasks().all().stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    fun saveTask(name: String, json: String) = viewModelScope.launch { db.tasks().put(SavedTaskEntity(name = name, json = json)) }
    fun renameTask(t: SavedTaskEntity, name: String) = viewModelScope.launch { db.tasks().put(t.copy(name = name)) }
    fun deleteTask(t: SavedTaskEntity) = viewModelScope.launch { db.tasks().delete(t) }

    // ---- Archives (ZIP only) ----
    val archive = MutableStateFlow<ArchiveState?>(null)

    fun openArchive(e: FileEntry) = viewModelScope.launch {
        val ext = e.extension
        if (ext != "zip" && ext != "7z" && ext != "rar") {
            archive.value = ArchiveState(e, emptyList(), "صيغة ${ext?.uppercase()} غير مدعومة للقراءة. يمكنك فتحها بتطبيق آخر.")
            return@launch
        }
        val l = withContext(Dispatchers.IO) {
            val cr = getApplication<Application>().contentResolver
            try {
                when (ext) {
                    "7z" -> ArchiveReaders.list7z(cr, Uri.parse(e.path))
                    "rar" -> ArchiveReaders.listRar(cr, Uri.parse(e.path))
                    else -> cr.openInputStream(Uri.parse(e.path))?.use { ZipLab.list(it) } ?: ZipLab.Listing(emptyList(), 0, "تعذر فتح الملف")
                }
            } catch (ex: Exception) { ZipLab.Listing(emptyList(), 0, "تعذر فتح الملف: ${ex.message}") }
        }
        archive.value = ArchiveState(e, l.items, listOfNotNull(l.error, if (l.unsafeSkipped > 0) "تم تجاهل ${l.unsafeSkipped} عنصراً بمسار غير آمن" else null).joinToString(" — ").ifEmpty { null })
    }

    /** names == null extracts everything. Existing files are NEVER replaced silently: they are skipped and counted. */
    fun extractArchive(e: FileEntry, names: Set<String>?, destTree: Uri, onDone: () -> Unit) = viewModelScope.launch {
        message.value = "جارٍ فك الضغط…"
        val (counts, note) = withContext(Dispatchers.IO) {
            val cr = getApplication<Application>().contentResolver
            var done = 0; var skipped = 0; var failed = 0; var note: String? = null; var totalBytes = 0L; val maxBytes = 20L * 1024 * 1024 * 1024
            try {
                (cr.openInputStream(Uri.parse(e.path)) ?: throw java.io.IOException("تعذر فتح الأرشيف")).use { ins ->
                    ZipLab.forEachFile(ins) { name, stream ->
                        if (names != null && name !in names) return@forEachFile
                        var doc: Uri? = null
                        try {
                            val segs = name.split('/')
                            val dirId = SafOps.ensureFolder(cr, destTree, segs.dropLast(1))
                            if (SafOps.childExists(cr, destTree, dirId, segs.last())) skipped++
                            else {
                                doc = SafOps.createFile(cr, destTree, dirId, segs.last()) ?: throw java.io.IOException("تعذر إنشاء الملف")
                                (cr.openOutputStream(doc, "w") ?: throw java.io.IOException("تعذر الكتابة")).use { o -> totalBytes += stream.copyTo(o) }
                                if (totalBytes > maxBytes) throw java.util.zip.ZipException("تجاوز الحد الأقصى لحجم الاستخراج (20 جيجابايت)؛ أُوقف حمايةً من الأرشيفات الخبيثة")
                                done++
                            }
                        } catch (ex: java.util.zip.ZipException) {
                            doc?.let { runCatching { android.provider.DocumentsContract.deleteDocument(cr, it) } }; throw ex
                        } catch (ex: Exception) {
                            doc?.let { runCatching { android.provider.DocumentsContract.deleteDocument(cr, it) } }; failed++
                        }
                    }
                }
            } catch (ex: java.util.zip.ZipException) {
                note = if (ex.message?.contains("encrypted", true) == true) "الأرشيف محمي بكلمة مرور (غير مدعوم)" else "الأرشيف تالف: ${ex.message}"
            } catch (ex: Exception) { note = "فشل: ${ex.message}" }
            intArrayOf(done, skipped, failed) to note
        }
        val summary = "استُخرج ${counts[0]}، متجاوَز (موجود) ${counts[1]}، فشل ${counts[2]}" + (note?.let { " — $it" } ?: "")
        db.logs().insert(OperationLog(type = "فك ضغط", timeMs = System.currentTimeMillis(), oldName = e.name, newName = "", oldPath = e.path,
            newPath = destTree.toString(), size = e.size, status = if (counts[2] == 0 && note == null) "DONE" else "FAILED", reason = summary))
        message.value = summary
        onDone(); rescan()
    }

    /** Undo is offered only for renames (the log keeps the new document URI + old name). Moves are NOT undoable yet. */
    fun undoRename(l: OperationLog) = viewModelScope.launch {
        val ok = withContext(Dispatchers.IO) { SafOps.rename(getApplication<Application>().contentResolver, Uri.parse(l.newPath), l.oldName) } != null
        if (ok) db.logs().setStatus(l.id, "UNDONE")
        message.value = if (ok) "تم التراجع: ${l.newName} ← ${l.oldName}" else "تعذر التراجع (تغيّر الملف أو رفض النظام)"
        if (ok) rescan()
    }

    // ---- Visually similar images (perceptual hash; local only) ----
    val similar = MutableStateFlow<List<List<FileEntry>>?>(null)
    val similarProgress = MutableStateFlow<String?>(null)
    val similarSkipped = MutableStateFlow(0)

    fun scanSimilar() = viewModelScope.launch {
        similarProgress.value = "جارٍ التحليل…"
        val (groups, skipped) = withContext(Dispatchers.IO) {
            val cr = getApplication<Application>().contentResolver
            val imgs = files.value.filter { it.type == FileType.IMAGE }
            val hashed = ArrayList<Pair<FileEntry, Long>>(); var skipped = 0
            imgs.forEachIndexed { i, e ->
                val h = ImageHasher.hash(cr, Uri.parse(e.path))
                if (h == null) skipped++ else hashed += e to h
                if (i % 25 == 0) similarProgress.value = "تحليل $i/${imgs.size}"
            }
            val byPath = hashed.associate { it.first.path to it.first }
            PerceptualHash.cluster(hashed.map { it.first.path to it.second }, 6).map { g -> g.map { byPath.getValue(it) } } to skipped
        }
        similar.value = groups; similarSkipped.value = skipped; similarProgress.value = null
    }

    /** Simple one-row log entry for single operations done in the browser (rename, new folder, delete). */
    fun logOp(type: String, oldName: String, newName: String, oldPath: String, newPath: String, ok: Boolean, reason: String? = null) = viewModelScope.launch {
        db.logs().insert(OperationLog(type = type, timeMs = System.currentTimeMillis(), oldName = oldName, newName = newName, oldPath = oldPath, newPath = newPath,
            size = 0, status = if (ok) "DONE" else "FAILED", reason = reason))
    }

    val reviewMonths = settings.reviewMonths.stateIn(viewModelScope, SharingStarted.Eagerly, 6)

    /** Home numbers, computed in the background once per change of the index and kept here, so returning to Home never recomputes them. */
    val homeStats = MutableStateFlow<HomeStats?>(null)
    val homeExtras = MutableStateFlow<HomeExtras?>(null)

    init {
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(files, reviewMonths) { f, m -> f to m }.collectLatest { (f, m) ->
                kotlinx.coroutines.delay(250)   // several index updates in a row (cache load, first scan) are merged into one computation
                val now = System.currentTimeMillis()
                homeStats.value = withContext(Dispatchers.Default) { HomeStatsCalc.basic(f, now, m) }
                homeExtras.value = withContext(Dispatchers.Default) { HomeStatsCalc.extras(f, emptyDirs.value, now) }
            }
        }
    }

    // ---- Compare two sources / detect missing files (read-only) ----
    val compareResult = MutableStateFlow<CompareUi?>(null)
    val compareBusy = MutableStateFlow(false)

    private class Loaded(val files: List<RelFile>, val failed: List<String>, val hash: (RelFile) -> String?, val error: String?)

    private suspend fun loadSource(cr: android.content.ContentResolver, s: SourceRef): Loaded {
        if (s.snapshotId != null) {
            val snap = db.snapshots().get(s.snapshotId) ?: return Loaded(emptyList(), listOf(""), { null }, "المرجع المحفوظ غير موجود")
            val arr = org.json.JSONArray(snap.json); val files = ArrayList<RelFile>(); val hashes = HashMap<String, String>()
            for (i in 0 until arr.length()) { val o = arr.getJSONObject(i); files += RelFile(o.getString("p"), o.getLong("s"), null); hashes[o.getString("p")] = o.getString("h") }
            return Loaded(files, emptyList(), { hashes[it.path] }, null)
        }
        if (s.zip) {
            val digest = HashMap<String, String>(); val files = ArrayList<RelFile>(); var err: String? = null
            try {
                (cr.openInputStream(s.uri) ?: throw java.io.IOException("تعذر فتح الأرشيف")).use { ins ->
                    ZipLab.digest(ins).forEach { (n, sz, h) -> files += RelFile(n, sz, null); digest[n] = h }
                }
            } catch (e: Exception) { err = "تعذرت قراءة الأرشيف «${s.label}»: ${e.message}" }
            return Loaded(files, if (err != null) listOf("") else emptyList(), { digest[it.path] }, err)
        }
        val (files, failed) = RelScanner.scan(cr, s.uri)
        return Loaded(files, failed, { f -> f.uri?.let { try { SafOps.sha256(cr, Uri.parse(it)) } catch (e: Exception) { null } } }, null)
    }


    /** Copies files that exist on only one side into the other folder (same relative paths). Never overwrites or deletes; journaled/resumable like other bulk ops. */
    fun copyMissing(a: SourceRef, b: SourceRef, fromA: Boolean, onDone: () -> Unit) = viewModelScope.launch {
        val src = if (fromA) a else b; val dst = if (fromA) b else a
        if (src.zip || dst.zip || src.snapshotId != null || dst.snapshotId != null) { message.value = "النسخ متاح بين مجلدين فقط (ليس أرشيفاً أو مرجعاً محفوظاً)"; return@launch }
        if (FolderGuard.isSameOrInside(src.label, dst.label) || FolderGuard.isSameOrInside(dst.label, src.label)) { message.value = "لا يمكن الدمج بين مجلد ومجلد داخله"; return@launch }
        val picked = MergePlan.missing(compareResult.value?.rows.orEmpty(), fromA)
        val items = picked.mapNotNull { r ->
            val f = (if (fromA) r.a else r.b) ?: return@mapNotNull null
            val dir = MergePlan.dirOf(r.path)
            FileEntry(f.uri ?: return@mapNotNull null, r.path.substringAfterLast('/'), f.size, f.modifiedMs, parent = dir) to dir
        }
        if (items.isEmpty()) { message.value = "لا توجد ملفات مفقودة للنسخ"; return@launch }
        val id = createOp("COPY", dst.uri, items)
        executePending(id); onDone()
    }

    // ---- Saved reference sets (local snapshots) ----
    val snapshots = db.snapshots().all().stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    fun deleteSnapshot(s: SnapshotEntity) = viewModelScope.launch { db.snapshots().delete(s) }

    fun saveSnapshot(src: SourceRef, name: String) = viewModelScope.launch {
        compareBusy.value = true; message.value = "جارٍ حفظ المرجع…"
        val text = withContext(Dispatchers.IO) {
            try {
                val l = loadSource(getApplication<Application>().contentResolver, src)
                val arr = org.json.JSONArray(); var skipped = 0
                l.files.forEach { f -> val h = l.hash(f); if (h == null) skipped++ else arr.put(org.json.JSONObject().put("p", f.path).put("s", f.size).put("h", h)) }
                db.snapshots().put(SnapshotEntity(name = name, createdMs = System.currentTimeMillis(), json = arr.toString()))
                "تم حفظ المرجع «$name»: ${arr.length()} ملف" + (if (skipped > 0) " (تعذر $skipped)" else "") +
                    (if (l.failed.isNotEmpty() || l.error != null) " — تنبيه: بعض المجلدات لم تُفحص فالمرجع ناقص" else "")
            } catch (e: Exception) { "تعذر حفظ المرجع: ${e.message}" }
        }
        message.value = text; compareBusy.value = false
    }

    fun runCompare(a: SourceRef, b: SourceRef) = viewModelScope.launch {
        compareBusy.value = true; compareResult.value = null
        val ui = withContext(Dispatchers.IO) {
            try {
                val cr = getApplication<Application>().contentResolver
                val la = loadSource(cr, a); val lb = loadSource(cr, b)
                CompareUi(SourceComparer.compare(la.files, lb.files, la.hash, lb.hash, la.failed, lb.failed),
                    listOfNotNull(la.error, lb.error).joinToString(" — ").ifEmpty { null })
            } catch (e: Exception) { CompareUi(emptyList(), "تعذرت المقارنة: ${e.message}") }
        }
        compareResult.value = ui; compareBusy.value = false
    }
}

data class SourceRef(val uri: Uri, val zip: Boolean, val label: String, val snapshotId: Long? = null)
data class CompareUi(val rows: List<CompareRow>, val note: String?)
