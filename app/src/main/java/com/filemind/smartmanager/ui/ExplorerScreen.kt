package com.filemind.smartmanager.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.filemind.smartmanager.AppViewModel
import com.filemind.smartmanager.ads.AdsManager
import com.filemind.smartmanager.core.*
import com.filemind.smartmanager.data.VaultManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private class ExRow(val f: File, val isDir: Boolean, val size: Long, val mod: Long)
private class ExVol(val label: String, val dir: File)

private fun hasAllFilesAccess() = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()

private fun exVolumes(ctx: Context): List<ExVol> {
    val out = ArrayList<ExVol>()
    out += ExVol("الذاكرة الداخلية", Environment.getExternalStorageDirectory())
    if (Build.VERSION.SDK_INT >= 30) runCatching {
        val sm = ctx.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        for (v in sm.storageVolumes) {
            val d = v.directory ?: continue
            if (v.isRemovable && v.state == Environment.MEDIA_MOUNTED) out += ExVol(v.getDescription(ctx), d)
        }
    }
    return out
}

/** One recycle-bin folder per volume, inside the app's own external dir so a rename (not a copy) is enough. */
private fun trashRoots(ctx: Context): List<File> = ctx.getExternalFilesDirs("trash").filterNotNull()

private fun trashRootFor(ctx: Context, f: File): File? = trashRoots(ctx).firstOrNull { d ->
    val vol = d.path.substringBefore("/Android/data/")
    f.path.startsWith("$vol/") && !f.path.contains("/Android/data/")
}

/**
 * Direct storage explorer (needs "all files access"): no folder has to be granted one by one.
 * Browse, open, multi-select (long-press), copy / cut / paste, rename, new folder, share, info and a recycle bin.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ExplorerScreen(vm: AppViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(hasAllFilesAccess()) }
    DisposableEffect(ctx) {
        val owner = ctx as? LifecycleOwner
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) granted = hasAllFilesAccess() }
        owner?.lifecycle?.addObserver(obs)
        onDispose { owner?.lifecycle?.removeObserver(obs) }
    }

    val vols = remember(granted) { exVolumes(ctx) }
    var path by remember { mutableStateOf<File?>(null) }
    var reload by remember { mutableStateOf(0) }
    var rows by remember { mutableStateOf<List<ExRow>>(emptyList()) }
    var unreadable by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    var clip by remember { mutableStateOf<List<File>>(emptyList()) }
    var clipMove by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf("") }
    var textInput by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    var showSort by remember { mutableStateOf(false) }
    var trashEntries by remember { mutableStateOf<List<FileTrash.Entry>>(emptyList()) }
    val msg by vm.message.collectAsState()
    val sortName by vm.settings.browserSort.collectAsState(initial = SortOrder.NAME_ASC.name)
    val sortOrder = SortOrder.fromName(sortName, SortOrder.NAME_ASC)
    val showHidden by vm.settings.browserShowHidden.collectAsState(initial = false)
    val trashDays by vm.settings.trashDays.collectAsState(initial = 30)

    LaunchedEffect(path) { selected.clear() }
    LaunchedEffect(path, reload, granted) {
        val p = path
        if (p == null || !granted) { rows = emptyList(); unreadable = false } else {
            val list = withContext(Dispatchers.IO) { p.listFiles()?.map { ExRow(it, it.isDirectory, if (it.isFile) it.length() else 0L, it.lastModified()) } }
            unreadable = list == null; rows = list.orEmpty()
        }
    }
    LaunchedEffect(granted) {   // empty the bin of anything older than the retention period
        if (granted && trashDays > 0) withContext(Dispatchers.IO) { trashRoots(ctx).forEach { FileTrash.purge(it, trashDays * DAY_MS, System.currentTimeMillis()) } }
    }

    val shown = remember(rows, sortOrder, showHidden) {
        val cmp = sortOrder.comparator()
        rows.filter { showHidden || !it.f.name.startsWith(".") }
            .sortedWith(compareByDescending<ExRow> { it.isDir }.thenComparator { a, b ->
                cmp.compare(SortKey(a.f.name, a.size, a.mod, a.f.extension), SortKey(b.f.name, b.size, b.mod, b.f.extension))
            })
    }
    val sel = shown.filter { it.f.path in selected }.map { it.f }

    fun goUp() { val p = path; if (p == null) onBack() else path = if (vols.any { it.dir.path == p.path }) null else p.parentFile }
    fun toggle(r: ExRow) { if (r.f.path in selected) selected.remove(r.f.path) else selected.add(r.f.path) }
    fun click(r: ExRow) {
        if (selected.isNotEmpty()) toggle(r)
        else if (r.isDir) path = r.f
        else vm.requestOpen(r.f.toURI().toString())
    }
    BackHandler(path != null || selected.isNotEmpty()) { if (selected.isNotEmpty()) selected.clear() else goUp() }

    fun doDelete(list: List<File>) {
        scope.launch {
            busy = "جارٍ الحذف…"; AdsManager.fileOperationInProgress = true
            var ok = 0; var fail = 0
            try {
                withContext(Dispatchers.IO) {
                    for (f in list) {
                        val success = if (trashDays > 0) trashRootFor(ctx, f)?.let { FileTrash.trash(it, f, System.currentTimeMillis()) } ?: false else f.deleteRecursively()
                        if (success) ok++ else fail++
                        vm.logOp(if (trashDays > 0) "سلة" else "حذف", f.name, "", f.path, "", success, if (!success) (if (trashDays > 0) "تعذر النقل إلى السلة (لم يُحذف شيء)" else "تعذر الحذف") else null)
                    }
                }
            } finally { AdsManager.fileOperationInProgress = false; busy = null }
            vm.message.value = if (fail == 0) "تم: $ok عنصر" + (if (trashDays > 0) " (في السلة)" else "") else "تم $ok وفشل $fail"
            selected.clear(); reload++; vm.rescan()
        }
    }

    fun paste() {
        val dest = path ?: return
        val items = clip; val move = clipMove
        scope.launch {
            busy = if (move) "جارٍ النقل…" else "جارٍ النسخ…"; AdsManager.fileOperationInProgress = true
            val s = try { withContext(Dispatchers.IO) { FileTreeOps.transfer(items, dest, move) } } finally { AdsManager.fileOperationInProgress = false; busy = null }
            vm.message.value = "تم: ${s.done} · تخطّي (الاسم موجود): ${s.skipped} · فشل: ${s.failed}" + (if (s.notes.isNotEmpty()) " — " + s.notes.first() else "")
            clip = emptyList(); reload++; vm.rescan()
        }
    }

    Scaffold(
        bottomBar = {
            if (selected.isNotEmpty()) BottomAppBar { Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton({
                    val uris = ArrayList<android.net.Uri>()
                    for (f in sel.filter { it.isFile }) runCatching { FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f) }.getOrNull()?.let { uris += it }
                    if (uris.isEmpty()) vm.message.value = "المشاركة للملفات فقط"
                    else ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "مشاركة"))
                }) { Text("مشاركة") }
                TextButton({ clip = sel; clipMove = false; selected.clear(); vm.message.value = "تم نسخ ${clip.size} عنصر — افتح المجلد الوجهة واضغط «لصق هنا»" }) { Text("نسخ") }
                TextButton({ clip = sel; clipMove = true; selected.clear(); vm.message.value = "جاهز للنقل: ${clip.size} عنصر — افتح المجلد الوجهة واضغط «لصق هنا»" }) { Text("قص") }
                if (sel.size == 1) {
                    TextButton({ textInput = sel[0].name; dialog = "rename" }) { Text("تسمية") }
                    TextButton({ dialog = "info" }) { Text("معلومات") }
                }
                if (sel.any { it.isFile }) TextButton({ dialog = "vault" }) { Text("🔒 خزنة") }
                TextButton({ dialog = "delete" }) { Text("حذف", color = MaterialTheme.colorScheme.error) }
            } }
            else if (clip.isNotEmpty() && path != null) BottomAppBar { Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${clip.size} عنصر (${if (clipMove) "قص" else "نسخ"})", Modifier.padding(start = 12.dp))
                TextButton({ paste() }, enabled = busy == null) { Text("لصق هنا") }
                TextButton({ clip = emptyList() }) { Text("إلغاء") }
            } }
        },
    ) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ goUp() }) { Text(if (path == null) "رجوع" else "↑ أعلى") }
                Text(path?.let { p -> if (vols.any { it.dir.path == p.path }) vols.first { it.dir.path == p.path }.label else p.name } ?: "الذاكرة", Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.titleMedium)
                if (granted && path != null) TextButton({ textInput = ""; dialog = "newfolder" }) { Text("＋مجلد") }
                if (granted) TextButton({ trashEntries = trashRoots(ctx).flatMap { FileTrash.list(it) }.sortedByDescending { it.trashedMs }; dialog = "trash" }) { Text("🗑️") }
            }
            msg?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
            busy?.let { Text(it); LinearProgressIndicator(Modifier.fillMaxWidth()) }

            when {
                Build.VERSION.SDK_INT < 30 -> Text("هذا المتصفح المباشر يتطلب أندرويد 11 أو أحدث. استخدم «المتصفح» لإضافة المجلدات.", Modifier.padding(16.dp))
                !granted -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("لتصفّح الذاكرة كلها مباشرة، دون اختيار كل مجلد بنفسك، فعّل «الوصول إلى كل الملفات» لـ FileMind.", style = MaterialTheme.typography.bodyMedium)
                    Text("الإذن يُستخدم لعرض ملفاتك ونقلها على جهازك فقط، ولا يُرفع منها شيء.", style = MaterialTheme.typography.bodySmall)
                    Button({ openAllFilesSettings(ctx) }) { Text("فتح إعدادات الإذن") }
                }
                path == null -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(vols) { v ->
                        Card(Modifier.fillMaxWidth().clickable { path = v.dir }) {
                            Column(Modifier.padding(14.dp)) {
                                Text("📱 " + v.label, style = MaterialTheme.typography.titleMedium)
                                Text("${fmtSize(v.dir.usableSpace)} متاحة من ${fmtSize(v.dir.totalSpace)}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                else -> {
                    LazyRowChips(showHidden, sortOrder, onHidden = { scope.launch { vm.settings.setBrowserShowHidden(!showHidden) } }, onSort = { showSort = true })
                    when {
                        unreadable -> Text("تعذرت قراءة هذا المجلد (محمي من النظام).", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                        shown.isEmpty() -> Text("المجلد فارغ", Modifier.padding(16.dp))
                        else -> LazyColumn(Modifier.weight(1f)) {
                            items(shown, key = { it.f.path }) { r ->
                                Row(
                                    Modifier.fillMaxWidth().background(if (r.f.path in selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else Color.Transparent)
                                        .combinedClickable(onClick = { click(r) }, onLongClick = { toggle(r) }).padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    ExIcon(r)
                                    Column(Modifier.weight(1f)) {
                                        Text(r.f.name, maxLines = 1)
                                        Text(if (r.isDir) "مجلد · " + fmtDate(r.mod) else fmtSize(r.size) + " · " + fmtDate(r.mod), style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSort) SortSheet(sortOrder, onPick = { o -> scope.launch { vm.settings.setBrowserSort(o.name) }; showSort = false }, onDismiss = { showSort = false })

    val one = sel.firstOrNull()
    if (dialog == "newfolder" && path != null) AlertDialog(
        onDismissRequest = { dialog = "" }, title = { Text("مجلد جديد") },
        text = { OutlinedTextField(textInput, { textInput = it }, singleLine = true) },
        confirmButton = { TextButton({
            val n = textInput.trim(); dialog = ""; val dir = path
            if (n.isNotEmpty() && dir != null) {
                val ok = !n.contains('/') && File(dir, n).let { !it.exists() && it.mkdir() }
                vm.logOp("مجلد جديد", "", n, dir.path, "", ok, if (!ok) "الاسم غير صالح أو موجود" else null)
                if (!ok) vm.message.value = "تعذر إنشاء المجلد (الاسم غير صالح أو موجود)"
                reload++
            }
        }) { Text("إنشاء") } },
        dismissButton = { TextButton({ dialog = "" }) { Text("إلغاء") } },
    )
    if (dialog == "rename" && one != null) AlertDialog(
        onDismissRequest = { dialog = "" }, title = { Text("إعادة تسمية") },
        text = { OutlinedTextField(textInput, { textInput = it }, singleLine = true) },
        confirmButton = { TextButton({
            val n = textInput.trim(); dialog = ""
            if (n.isNotEmpty() && n != one.name) {
                val target = File(one.parentFile, n)
                val ok = !n.contains('/') && !target.exists() && one.renameTo(target)
                vm.logOp("إعادة تسمية", one.name, n, one.path, target.path, ok, if (!ok) "الاسم موجود أو غير صالح" else null)
                if (ok) { selected.clear(); vm.rescan() } else vm.message.value = "تعذرت إعادة التسمية (الاسم موجود أو غير صالح)"
                reload++
            }
        }) { Text("تنفيذ") } },
        dismissButton = { TextButton({ dialog = "" }) { Text("إلغاء") } },
    )
    if (dialog == "info" && one != null) AlertDialog(
        onDismissRequest = { dialog = "" }, title = { Text(one.name) },
        text = { Text("المسار: ${one.path}\nالنوع: ${if (one.isDirectory) "مجلد" else (one.extension.ifEmpty { "بلا امتداد" })}\nالحجم: ${if (one.isDirectory) "—" else fmtSize(one.length())}\nآخر تعديل: ${fmtDate(one.lastModified())}") },
        confirmButton = { TextButton({ dialog = "" }) { Text("إغلاق") } },
    )
    if (dialog == "delete" && sel.isNotEmpty()) AlertDialog(
        onDismissRequest = { dialog = "" }, title = { Text("حذف ${sel.size} عنصر؟") },
        text = { Text(
            (if (trashDays > 0) "سيُنقل إلى السلة (🗑️) ويمكن استرجاعه خلال $trashDays يوماً." else "الحذف نهائي ولا يمكن التراجع عنه.") +
                (if (sel.any { it.isDirectory }) "\nالمجلدات تُحذف بكل محتوياتها." else "")
        ) },
        confirmButton = { TextButton({ val list = sel.toList(); dialog = ""; doDelete(list) }) { Text(if (trashDays > 0) "نقل إلى السلة" else "حذف نهائي", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ dialog = "" }) { Text("إلغاء") } },
    )
    if (dialog == "vault" && sel.any { it.isFile }) AlertDialog(
        onDismissRequest = { dialog = "" }, title = { Text("نقل ${sel.count { it.isFile }} ملف إلى الخزنة؟") },
        text = { Text("تُشفَّر الملفات داخل التطبيق ثم يُحذف الأصل بعد التحقق من سلامة النسخة المشفّرة. المجلدات تُتجاهل. لا تُفتح إلا ببصمتك من «الخزنة».") },
        confirmButton = { TextButton({
            val list = sel.filter { it.isFile }; dialog = ""
            scope.launch {
                busy = "جارٍ التشفير…"; AdsManager.fileOperationInProgress = true
                var ok = 0; var fail = 0; var kept = 0
                try {
                    withContext(Dispatchers.IO) {
                        val store = VaultManager.get(ctx)
                        for (f in list) {
                            try {
                                f.inputStream().use { store.add(f.name, f.path, it, System.currentTimeMillis()) }
                                ok++
                                if (!runCatching { java.nio.file.Files.deleteIfExists(f.toPath()) }.isSuccess) kept++
                            } catch (e: Exception) { fail++ }
                        }
                    }
                } finally { AdsManager.fileOperationInProgress = false; busy = null }
                vm.message.value = "أُضيف $ok إلى الخزنة" + (if (fail > 0) " وفشل $fail" else "") + (if (kept > 0) " — تعذر حذف الأصل لـ $kept" else "")
                selected.clear(); reload++; vm.rescan()
            }
        }) { Text("نقل إلى الخزنة") } },
        dismissButton = { TextButton({ dialog = "" }) { Text("إلغاء") } },
    )
    if (dialog == "trash") AlertDialog(
        onDismissRequest = { dialog = "" }, title = { Text("السلة") },
        text = {
            if (trashEntries.isEmpty()) Text("السلة فارغة.") else Column(Modifier.verticalScroll(rememberScrollState())) {
                trashEntries.forEach { e ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(e.stored.name, maxLines = 1)
                        Text("من: " + e.originalPath.substringBeforeLast('/') + " · " + fmtDate(e.trashedMs), style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton({
                                scope.launch {
                                    val back = withContext(Dispatchers.IO) { FileTrash.restore(e) }
                                    vm.message.value = if (back != null) "تم الاسترجاع: ${back.name}" else "تعذر الاسترجاع"
                                    trashEntries = trashEntries - e; reload++; vm.rescan()
                                }
                            }) { Text("استرجاع") }
                            TextButton({ scope.launch { withContext(Dispatchers.IO) { FileTrash.deleteForever(e) }; trashEntries = trashEntries - e } }) { Text("حذف نهائي", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ dialog = "" }) { Text("إغلاق") } },
        dismissButton = { if (trashEntries.isNotEmpty()) TextButton({ val all = trashEntries; scope.launch { withContext(Dispatchers.IO) { all.forEach { FileTrash.deleteForever(it) } }; trashEntries = emptyList() } }) { Text("إفراغ السلة", color = MaterialTheme.colorScheme.error) } },
    )
}

@Composable
private fun LazyRowChips(showHidden: Boolean, sortOrder: SortOrder, onHidden: () -> Unit, onSort: () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(showHidden, { onHidden() }, { Text("المخفية") })
        AssistChip({ onSort() }, { Text("⇅ " + sortOrder.shortLabel) })
    }
}

@Composable
private fun ExIcon(r: ExRow) {
    if (r.isDir) Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Text("📁", style = MaterialTheme.typography.titleLarge) }
    else {
        val ext = r.f.extension
        val c = Color(FileType.fromExtension(ext.ifEmpty { null }).let { if (r.f.name.startsWith(".")) FileType.HIDDEN_ARGB else it.argb })
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(c), contentAlignment = Alignment.Center) {
            Text(ext.ifEmpty { "؟" }.take(4).uppercase(), color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}
