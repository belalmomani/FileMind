package com.filemind.smartmanager.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import com.filemind.smartmanager.core.SortOrder
import com.filemind.smartmanager.core.SortKey
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.filemind.smartmanager.AppViewModel
import com.filemind.smartmanager.BuildConfig
import com.filemind.smartmanager.ads.AdsManager
import com.filemind.smartmanager.AppLinks
import com.filemind.smartmanager.core.SmartSuggestions
import com.filemind.smartmanager.core.*
import com.filemind.smartmanager.data.ThemeMode
import kotlinx.coroutines.launch

private fun mediaPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
    else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: AppViewModel, openCategory: (Category) -> Unit, openQuery: (String, FileFilter) -> Unit, openFolders: () -> Unit, openTrash: () -> Unit, openOps: () -> Unit, openSettings: () -> Unit, openStorage: () -> Unit, openOrganizer: () -> Unit, openDuplicates: () -> Unit, openArchives: () -> Unit, openTimeline: () -> Unit, openCompare: () -> Unit, openBrowser: () -> Unit, openExplorer: () -> Unit = {}, openWhatsApp: () -> Unit = {},
    openVault: () -> Unit = {}, openPhotoClean: () -> Unit = {}, openTransfer: () -> Unit = {}) {
    val ctx = LocalContext.current
    val files by vm.files.collectAsState()
    val scanning by vm.scanning.collectAsState()
    val scanStatus by vm.scanStatus.collectAsState()
    val scanSummary by vm.scanSummary.collectAsState()
    val failed by vm.failedFolders.collectAsState()
    val roots by vm.roots.collectAsState()
    val pending by vm.pendingOps.collectAsState()
    val running by vm.opProgress.collectAsState()
    val now = remember(files) { System.currentTimeMillis() }
    val reviewMonths by vm.reviewMonths.collectAsState()
    val indexTime by vm.indexTime.collectAsState()
    var granted by remember { mutableStateOf(mediaPermissions().all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }) }
    var showRationale by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf("") }
    var askMsg by remember { mutableStateOf<String?>(null) }
    val mostUsed by vm.mostUsed.collectAsState()
    var showAsk by remember { mutableStateOf(false) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    androidx.activity.compose.BackHandler(enabled = drawer.isOpen) { drawerScope.launch { drawer.close() } }
    LaunchedEffect(Unit) { vm.refreshMostUsed() }
    val allFiles by vm.allFilesAccess.collectAsState()
    val gridCols by vm.settings.gridColumns.collectAsState(initial = 0)
    // Removable volumes (USB OTG / SD card) detected through StorageManager; access still needs the user's folder grant (SAF).
    val storageManager = remember { ctx.getSystemService(android.content.Context.STORAGE_SERVICE) as android.os.storage.StorageManager }
    var volumeTick by remember { mutableStateOf(0) }
    DisposableEffect(Unit) {
        val receiver = object : android.content.BroadcastReceiver() { override fun onReceive(c: android.content.Context?, i: Intent?) { volumeTick++ } }
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED); addAction(Intent.ACTION_MEDIA_UNMOUNTED); addAction(Intent.ACTION_MEDIA_REMOVED); addAction(Intent.ACTION_MEDIA_EJECT)
            addDataScheme("file")
        }
        ContextCompat.registerReceiver(ctx, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        onDispose { runCatching { ctx.unregisterReceiver(receiver) } }
    }
    val newVolumes = remember(volumeTick, roots, scanning) {
        runCatching {
            storageManager.storageVolumes.filter { v ->
                v.isRemovable && v.state == android.os.Environment.MEDIA_MOUNTED && v.uuid != null && roots.none { r -> r.contains(v.uuid!!, ignoreCase = true) }
            }
        }.getOrDefault(emptyList())
    }
    val volumeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data
        if (r.resultCode == android.app.Activity.RESULT_OK && uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            vm.addRoot(uri)
        }
    }
    val bgRunning by com.filemind.smartmanager.data.BackgroundOps.running.collectAsState()
    var bgAfterPermission by remember { mutableStateOf<Long?>(null) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Background work runs even if the notification permission is refused.
        bgAfterPermission?.let { com.filemind.smartmanager.data.ResumeOpsWorker.enqueue(ctx, it) }; bgAfterPermission = null
    }
    fun startBackground(id: Long) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            bgAfterPermission = id; notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else com.filemind.smartmanager.data.ResumeOpsWorker.enqueue(ctx, id)
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        granted = r.values.all { it }; vm.rescan()
    }
    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            vm.addRoot(uri)
        }
    }
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val text = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (r.resultCode == android.app.Activity.RESULT_OK && text != null) {
            ask = text
            val q = ArabicQueryParser.parse(text)
            askMsg = if (q.isConfident) "فهمت: " + q.toFileFilter(System.currentTimeMillis()).describe().joinToString(" · ") + " — اضغط «اسأل» للتأكيد"
            else "لم أفهم «$text». وضّح النوع أو الحجم أو السنة."
        }
    }
    LaunchedEffect(Unit) { vm.rescanIfStale() }

    val counts = remember(files, reviewMonths) { Category.entries.associateWith { c ->
        if (c == Category.STALE) files.count { it.modifiedMs != null && now - it.modifiedMs > reviewMonths * 30L * DAY_MS } else files.count { c.test(it, now) }
    } }
    val totalSize = remember(files) { files.sumOf { it.size } }
    val showThumbs by vm.settings.showThumbs.collectAsState(initial = true)
    // Cover of each tile = the newest NON-hidden image/video that belongs to that same category (no image => plain colour tile).
    val covers = remember(files, reviewMonths) {
        val media = files.filter { (it.type == FileType.IMAGE || it.type == FileType.VIDEO) && !it.isHidden }
        Category.entries.associateWith { c ->
            media.filter { if (c == Category.STALE) it.modifiedMs != null && now - it.modifiedMs > reviewMonths * 30L * DAY_MS else c.test(it, now) }
                .maxByOrNull { it.exifDateMs ?: it.modifiedMs ?: 0L }
        }
    }

    // One scrollable grid: header (search, status, buttons) spans the full width, then the category tiles. Nothing is hidden on small screens.
    val drawerItems = listOf(
        HomeEntry("اسأل ملفاتك", "🔍", Color.Unspecified, Color.Unspecified) { showAsk = true },
        HomeEntry("العمليات", "📋", Color.Unspecified, Color.Unspecified, openOps),
        HomeEntry("الأرشيفات", "📦", Color.Unspecified, Color.Unspecified, openArchives),
        HomeEntry("الإعدادات", "⚙️", Color.Unspecified, Color.Unspecified, openSettings),
        HomeEntry("السلة", "🗑️", Color.Unspecified, Color.Unspecified, openTrash),
    )
    val topActions = listOf(
        HomeEntry("آلة الزمن", "⏳", Color.Unspecified, Color.Unspecified, openTimeline),
        HomeEntry("المكررات", "📑", Color.Unspecified, Color.Unspecified, openDuplicates),
        HomeEntry("مقارنة", "⚖️", Color.Unspecified, Color.Unspecified, openCompare),
    )
    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet {
                Text("FileMind", Modifier.padding(horizontal = 24.dp, vertical = 20.dp), style = MaterialTheme.typography.headlineSmall)
                HorizontalDivider()
                drawerItems.forEach { d ->
                    NavigationDrawerItem(
                        label = { Text(d.label) }, icon = { Text(d.glyph, fontSize = 20.sp) }, selected = false,
                        onClick = { drawerScope.launch { drawer.close() }; d.onClick() },
                        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                    )
                }
            }
        },
    ) {
    Column(Modifier.fillMaxSize()) {
    HomeTopBar(onMenu = { drawerScope.launch { drawer.open() } }, actions = topActions)
    LazyVerticalGrid(GridCells.Fixed(if (gridCols > 0) gridCols else 2), Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!granted) Card { Column(Modifier.padding(12.dp)) {
            Text("لعرض الصور والفيديو والصوتيات في التصنيفات نحتاج إذن قراءة الوسائط. لن تُرفع ملفاتك لأي خادم.")
            TextButton({ showRationale = true }) { Text("منح الإذن") }
        } }
        if (running == null) newVolumes.forEach { v ->
            Card { Column(Modifier.padding(12.dp)) {
                Text("تم اكتشاف وحدة تخزين خارجية: ${v.getDescription(ctx)}")
                Text("لا يُقرأ أي ملف قبل أن تمنح الوصول بنفسك وتختار المجلد.", style = MaterialTheme.typography.bodySmall)
                TextButton({
                    if (android.os.Build.VERSION.SDK_INT >= 29) volumeLauncher.launch(v.createOpenDocumentTreeIntent()) else treeLauncher.launch(null)
                }) { Text("منح الوصول وإضافتها") }
            } }
        }
        running?.let { Row(verticalAlignment = Alignment.CenterVertically) { Text("جارٍ التنفيذ: $it ملف", Modifier.weight(1f), color = MaterialTheme.colorScheme.primary); TextButton({ vm.stopOp() }) { Text("إيقاف") } } }
        if (running == null) pending.forEach { p ->
            Card { Column(Modifier.padding(12.dp)) {
                Text("عملية غير مكتملة: بقي ${p.remaining} ملف")
                Row {
                    TextButton({ vm.resumeOp(p.opId) }, enabled = !bgRunning) { Text("استكمال") }
                    TextButton({ startBackground(p.opId) }, enabled = !bgRunning) { Text("في الخلفية") }
                    TextButton({ vm.discardOp(p.opId) }, enabled = !bgRunning) { Text("تجاهل") }
                }
                if (bgRunning) Text("تعمل عملية في الخلفية؛ التعارضات فيها تُترك دون استبدال (القديم يبقى) وتُسجَّل كمتجاوَزة. يمكن إيقافها من الإشعار.", style = MaterialTheme.typography.bodySmall)
            } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ treeLauncher.launch(null) }) { Text("إضافة مجلد / بطاقة SD") }
            OutlinedButton({ vm.rescan() }) { Text(if (scanning) scanStatus.ifEmpty { "جارٍ الفحص…" } else "إعادة الفحص") }
        }
        Text("${files.size} ملف · ${fmtSize(totalSize)} · ${roots.size} مجلد مضاف" + if (failed.isNotEmpty()) " · تعذر فحص ${failed.size} مجلد" else "", style = MaterialTheme.typography.bodySmall)
        indexTime?.let { Text("الفهرس المحلي (نسخة مخبأة قد تكون قديمة) محدّث: ${fmtDate(it)}" + if (scanning) " — " + scanStatus.ifEmpty { "جارٍ التحديث…" } else "", style = MaterialTheme.typography.bodySmall) }
        if (!scanning && scanSummary.isNotEmpty()) Text(scanSummary, style = MaterialTheme.typography.labelSmall)
        if (failed.isNotEmpty()) Text("المجلدات التي تعذر فحصها غير محسوبة (لا تُعتبر فارغة).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        if (android.os.Build.VERSION.SDK_INT >= 30 && !allFiles) Card { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("المستندات وAPK والمضغوطات والملفات المخفية لا تظهر", style = MaterialTheme.typography.titleSmall)
            Text("يحجب أندرويد هذه الملفات عن التطبيقات. لعرضها فعّل «الوصول لكل الملفات»: إذن اختياري يُمنح من إعدادات النظام ويمكنك سحبه في أي وقت.", style = MaterialTheme.typography.bodySmall)
            TextButton({ openAllFilesSettings(ctx) }) { Text("تفعيل الوصول لكل الملفات") }
        } }
        // ---- Explorer-style entry points: visible search, quick access, newest files, clean-up hints ----
        OutlinedButton({ showAsk = true }, Modifier.fillMaxWidth()) { Text("🔍  اسأل ملفاتك أو ابحث بصوتك…") }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("التنزيلات" to "Download", "الكاميرا" to "DCIM", "لقطات الشاشة" to "Screenshots", "واتساب" to "WhatsApp", "المستندات" to "Documents").forEach { (label, key) ->
                AssistChip({ openQuery(label, FileFilter(folderContains = key)) }, { Text(label) })
            }
        }
        val homeDeleter = rememberDeleter(vm) { }
        var confirmRecent by remember { mutableStateOf<FileEntry?>(null) }
        confirmRecent?.let { e ->
            AlertDialog(
                onDismissRequest = { confirmRecent = null },
                title = { Text("حذف «${e.name}»؟") },
                text = { Text("يُنقل إلى السلة إن أمكن، وإلا يُحذف بعد تأكيد النظام.") },
                confirmButton = { TextButton({ confirmRecent = null; homeDeleter(listOf(e)) }) { Text("حذف", color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton({ confirmRecent = null }) { Text("إلغاء") } },
            )
        }
        val recentFiles by produceState(emptyList<FileEntry>(), files) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { SmartSuggestions.recent(files, 10) } }
        if (recentFiles.isNotEmpty()) {
            Text("آخر الملفات", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                recentFiles.forEach { f ->
                    Card(Modifier.width(130.dp).clickable { vm.requestOpen(f.path) }) {
                        Column(Modifier.padding(10.dp)) { Text(f.name, maxLines = 2, style = MaterialTheme.typography.bodySmall); Text(fmtSize(f.size), style = MaterialTheme.typography.labelSmall); TextButton({ confirmRecent = f }) { Text("🗑️ حذف", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) } }
                    }
                }
            }
        }
        val smart by produceState(SmartSuggestions.Result(emptyList(), 0L), files, reviewMonths) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { SmartSuggestions.build(files, System.currentTimeMillis(), reviewMonths) } }
        if (smart.items.isNotEmpty()) Card { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("💡 اقتراحات ذكية للتنظيف", style = MaterialTheme.typography.titleSmall)
            Text("يمكنك تحرير حتى ${fmtSize(smart.freeableBytes)} بعد المراجعة — لا يُحذف شيء دون تأكيدك.", style = MaterialTheme.typography.bodySmall)
            smart.items.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${s.title}: ${s.count} ملف · ${fmtSize(s.bytes)}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton({ openCategory(s.category) }) { Text("مراجعة") }
                }
            }
        } }
        val emptyTree = remember { FolderTree.build(emptyList()) }
        val folderTree by produceState(emptyTree, files) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { FolderTree.build(files) } }
        val forecast by vm.storageForecast.collectAsState()
        forecast?.let { f ->
            val tops = folderTree.children.values.sortedByDescending { it.totalSize }.take(4)
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("📈 توقّع الذاكرة", style = MaterialTheme.typography.titleSmall)
                Text(
                    when {
                        f.daysToFull == null -> "استهلاكك مستقر؛ لا خطر على المدى القريب."
                        f.daysToFull > 365 -> "بمعدلك الحالي لن تمتلئ ذاكرتك قبل أكثر من سنة."
                        else -> "بهذا المعدل (~${fmtSize(f.bytesPerDay)} يومياً) ستمتلئ ذاكرتك خلال ~${f.daysToFull} يوماً."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                if (tops.isNotEmpty()) Text("من أكل مساحتي؟ " + tops.joinToString(" · ") { "${it.name} (${fmtSize(it.totalSize)})" }, style = MaterialTheme.typography.bodySmall)
            } }
        }
        val whatsApp by produceState<WhatsAppCleaner.Result?>(null, files) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { WhatsAppCleaner.analyze(files, System.currentTimeMillis(), 6) }
        }
        whatsApp?.takeIf { it.bytes > 0 }?.let { w ->
            Card(Modifier.fillMaxWidth().clickable { openWhatsApp() }) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("💬 واتساب يستهلك ${fmtSize(w.bytes)}", style = MaterialTheme.typography.titleSmall)
                Text("اضغط لمراجعة القديم وما أرسلته وتحرير المساحة — لا يُحذف شيء دون تأكيدك.", style = MaterialTheme.typography.bodySmall)
            } }
        }
        val usedNodes = remember(mostUsed, folderTree) { mostUsed.mapNotNull { u -> FolderTree.find(folderTree, u.path)?.let { u to it } } }
        if (usedNodes.isNotEmpty()) {
            Text("الأكثر استخداماً (المجلدات)", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                usedNodes.forEach { (u, n) -> UsedFolderCard(n, u.count) { vm.foldersStartPath = u.path; openFolders() } }
            }
        }
        HomeIconGrid(listOf(
            HomeEntry("الذاكرة", "📱", Color(0xFF81C784), Color(0xFF388E3C), openExplorer),
                HomeEntry("المتصفح", "📂", Color(0xFFFFB74D), Color(0xFFFB8C00), openBrowser),
                HomeEntry("الخزنة", "🔒", Color(0xFFB39DDB), Color(0xFF7E57C2), openVault),
                HomeEntry("تنظيف الصور", "🖼️", Color(0xFF4DD0E1), Color(0xFF00ACC1), openPhotoClean),
                HomeEntry("للكمبيوتر", "💻", Color(0xFF90A4AE), Color(0xFF546E7A), openTransfer),
            HomeEntry("المجلدات", "🗂️", Color(0xFF4DB6AC), Color(0xFF00897B), openFolders),
            HomeEntry("التخزين", "📊", Color(0xFF4FC3F7), Color(0xFF0288D1), openStorage),
            HomeEntry("التنظيم", "✨", Color(0xFFBA68C8), Color(0xFF8E24AA), openOrganizer),
        ))
        } }
            items(Category.entries.toList()) { c ->
                val cover = covers[c]
                Box(Modifier.clip(RoundedCornerShape(16.dp)).background(Color(c.argb).copy(alpha = 0.85f)).clickable { openCategory(c) }.fillMaxWidth().heightIn(min = 110.dp)) {
                    if (showThumbs && cover != null && c != Category.HIDDEN) {
                        WallThumb(cover.path, Modifier.matchParentSize(), video = cover.type == FileType.VIDEO, sizeDp = 160)
                        Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.10f), Color.Black.copy(alpha = 0.65f)))))
                    }
                    Column(Modifier.padding(12.dp)) {
                        Text(if (c == Category.STALE) "تحتاج مراجعة — منذ $reviewMonths أشهر" else c.titleAr, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                        Text("${counts[c]}", color = Color.White, style = MaterialTheme.typography.headlineSmall)
                    }
                }
            }
    }
    } }
    if (showAsk) ModalBottomSheet(onDismissRequest = { showAsk = false }) {
        Column(Modifier.padding(16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("اسأل ملفاتك", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(ask, { ask = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("اسأل ملفاتك: مثل «اعرض كل ملفات ZIP من سنة 2025»") })
            TextButton({
                try {
                    voiceLauncher.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar"))
                } catch (e: Exception) { askMsg = "التعرف الصوتي غير متاح على هذا الجهاز" }
            }) { Text("🎤") }
            Button({
                val q = ArabicQueryParser.parse(ask)
                if (q.isConfident) { askMsg = null; showAsk = false; openQuery(ask, q.toFileFilter(System.currentTimeMillis())) }
                else askMsg = if (q.unrecognized.isEmpty()) "لم أفهم الطلب. وضّح النوع أو الحجم أو السنة." else "لم أفهم: " + q.unrecognized.joinToString(" ") + " — وضّح المقصود."
            }) { Text("اسأل") }
        }
        askMsg?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
    if (showRationale) AlertDialog(
        onDismissRequest = { showRationale = false },
        title = { Text("إذن قراءة الوسائط") },
        text = { Text("يُستخدم فقط لعرض الصور والفيديو والصوتيات وتصنيفها على جهازك. الوصول لبقية المجلدات يتم باختيارك عبر «إضافة مجلد».") },
        confirmButton = { TextButton({ showRationale = false; permLauncher.launch(mediaPermissions()) }) { Text("متابعة") } },
        dismissButton = { TextButton({ showRationale = false }) { Text("لاحقاً") } },
    )
}

/** Top bar of the Home screen: menu button (opens the side drawer), title, and three quick actions. */
@Composable
private fun HomeTopBar(onMenu: () -> Unit, actions: List<HomeEntry>) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onMenu) { Text("☰", fontSize = 26.sp) }
        Text("FileMind", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        actions.forEach { a ->
            Column(
                Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = a.onClick).padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { Text(a.glyph, fontSize = 22.sp); Text(a.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
        }
    }
}

/** One of the five most-entered folders: its size-coloured icon, name, file count and visit count. */
@Composable
private fun UsedFolderCard(n: FolderNode, count: Int, onClick: () -> Unit) {
    Column(Modifier.width(104.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SizeFolderIcon(n.size, Modifier.size(72.dp, 58.dp))
        Text(n.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        Text("${n.totalFiles} ملف", style = MaterialTheme.typography.labelSmall)
        Text("دخول $count×", style = MaterialTheme.typography.labelSmall)
    }
}

/** Opens the system screen where the user can allow "all files access" for this app (Android 11+). */
fun openAllFilesSettings(ctx: android.content.Context) {
    val intents = listOf(
        android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:" + ctx.packageName)),
        android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
    )
    for (i in intents) { try { ctx.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (e: Exception) { } }
}

/** One launcher-style entry of the Home screen: coloured icon tile + label. */
private class HomeEntry(val label: String, val glyph: String, val c1: Color, val c2: Color, val onClick: () -> Unit)

@Composable
private fun HomeIconGrid(items: List<HomeEntry>) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { e -> HomeIcon(e, Modifier.weight(1f)) }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun HomeIcon(e: HomeEntry, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = e.onClick).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(64.dp).shadow(6.dp, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp))
                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(e.c1, e.c2))),
            contentAlignment = Alignment.Center,
        ) { Text(e.glyph, fontSize = 30.sp) }
        Spacer(Modifier.height(6.dp))
        Text(e.label, style = MaterialTheme.typography.labelMedium, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
fun FoldersScreen(vm: AppViewModel, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val files by vm.files.collectAsState()
    val showThumbs by vm.settings.showThumbs.collectAsState(initial = true)
    val sort = rememberScreenSort(vm, "folders", SortOrder.NAME_ASC, NO_TYPE_ORDERS)
    var path by remember { mutableStateOf(vm.foldersStartPath.also { vm.foldersStartPath = "" }) }
    LaunchedEffect(path) { if (path.isNotEmpty()) vm.recordFolder(path) }   // feeds "most used folders" on Home
    val empties by vm.emptyDirs.collectAsState()
    val allFiles by vm.allFilesAccess.collectAsState()
    val ctx = LocalContext.current
    var showHidden by remember { mutableStateOf(true) }
    val emptyRoot = remember { FolderTree.build(emptyList()) }
    val folderDeleter = rememberDeleter(vm) { }
    var confirmEntries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var confirmLabel by remember { mutableStateOf("") }
    val folderTrashDays by vm.settings.trashDays.collectAsState(initial = 30)
    fun collectFiles(n: FolderNode): List<FileEntry> = n.files + n.children.values.flatMap { collectFiles(it) }
    val root by produceState(emptyRoot, files, empties) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { FolderTree.build(files, empties) } }
    val node = FolderTree.find(root, path) ?: root
    // Back goes up one folder first, and leaves the screen only from the top.
    androidx.activity.compose.BackHandler(enabled = path.isNotEmpty()) { path = path.substringBeforeLast('/', "") }
    val cmp = sort.order.comparator()
    val subfolders = remember(node, sort.order, showHidden) {
        node.children.values.filter { showHidden || !it.name.startsWith(".") }.sortedWith { a, b -> cmp.compare(SortKey(a.name, a.totalSize, a.newestMs, ""), SortKey(b.name, b.totalSize, b.newestMs, "")) }
    }
    val direct = remember(node, sort.order, showHidden) { node.files.filter { showHidden || !it.isHidden }.sortedByOrder(sort.order) }
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ if (path.isEmpty()) onBack() else path = path.substringBeforeLast('/', "") }) { Text(if (path.isEmpty()) "رجوع" else "↑ المجلد الأعلى") }
            Spacer(Modifier.weight(1f)); FilterChip(showHidden, { showHidden = !showHidden }, { Text("المخفية") }); Spacer(Modifier.width(6.dp)); SortChip(sort)
        }
        // Breadcrumb like the system explorer: all files > internal storage > Download > ...
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ path = "" }) { Text("وحدة التخزين الداخلية") }
            var acc = ""
            path.split('/').filter { it.isNotEmpty() }.forEach { seg ->
                acc = if (acc.isEmpty()) seg else "$acc/$seg"
                val target = acc
                Text("›"); TextButton({ path = target }) { Text(seg) }
            }
        }
        FolderSizeLegend()
        if (android.os.Build.VERSION.SDK_INT >= 30 && !allFiles) Card { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("ترى هنا الصور والفيديو والصوت فقط", style = MaterialTheme.typography.titleSmall)
            Text("يحجب أندرويد 11 فأحدث باقي الملفات (مستندات، APK، مضغوطات، مخفية) والمجلدات الفارغة عن التطبيقات. فعّل «الوصول لكل الملفات» لتظهر كلها كما في مستكشف النظام.", style = MaterialTheme.typography.bodySmall)
            TextButton({ openAllFilesSettings(ctx) }) { Text("تفعيل الوصول لكل الملفات") }
        } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${node.totalFiles} ملف · ${fmtSize(node.totalSize)}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            if (path.isNotEmpty()) TextButton({ onOpen(path) }) { Text("عرض ملفاته كقائمة") }
            if (path.isNotEmpty() && node.totalFiles > 0) TextButton({ confirmEntries = collectFiles(node); confirmLabel = "المجلد «" + node.name + "»" }) { Text("🗑️ حذف المجلد", color = MaterialTheme.colorScheme.error) }
        }
        if (confirmEntries.isNotEmpty()) AlertDialog(
            onDismissRequest = { confirmEntries = emptyList() },
            title = { Text("حذف $confirmLabel؟") },
            text = { Text("سيُحذف ${confirmEntries.size} ملف بكل ما بداخله. " + (if (folderTrashDays > 0) "يُنقل إلى السلة إن أمكن، وإلا يُحذف بعد تأكيد النظام." else "الحذف نهائي ولا يمكن التراجع عنه.")) },
            confirmButton = { TextButton({ val l = confirmEntries; confirmEntries = emptyList(); folderDeleter(l) }) { Text("حذف", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ confirmEntries = emptyList() }) { Text("إلغاء") } },
        )
        if (subfolders.isEmpty() && direct.isEmpty()) Text("لا توجد ملفات.", Modifier.padding(16.dp))
        LazyColumn {
            items(subfolders, key = { "d:" + it.path }) { d ->
                Row(Modifier.fillMaxWidth().clickable { path = d.path }.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SizeFolderIcon(d.size)
                    Column(Modifier.weight(1f)) {
                        Text(d.name, maxLines = 1)
                        Text("${d.totalFiles} ملف · ${fmtSize(d.totalSize)}" + (if (d.children.isNotEmpty()) " · ${d.children.size} مجلد" else ""), style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton({ confirmEntries = collectFiles(d); confirmLabel = "المجلد «" + d.name + "»" }) { Text("🗑️") }
                    Text("›")
                }
            }
            items(direct, key = { "f:" + it.path }) { e ->
                Row(Modifier.fillMaxWidth().clickable { vm.requestOpen(e.path) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (showThumbs && e.type == FileType.IMAGE) WallThumb(e.path, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)), sizeDp = 44)
                    else Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(Color(if (e.isHidden) FileType.HIDDEN_ARGB else e.type.argb)), contentAlignment = Alignment.Center) {
                        Text((e.extension ?: "").take(4).uppercase(), color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(e.name, maxLines = 1)
                        Text(fmtSize(e.size) + (e.modifiedMs?.let { " · " + fmtDate(it) } ?: ""), style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton({ confirmEntries = listOf(e); confirmLabel = "الملف «" + e.name + "»" }) { Text("🗑️") }
                }
            }
        }
    }
}

@Composable
fun OperationsScreen(vm: AppViewModel, onBack: () -> Unit) {
    val logs by vm.logs.collectAsState()
    val msg by vm.message.collectAsState()
    val running by vm.opProgress.collectAsState()
    var q by remember { mutableStateOf("") }
    val sort = rememberScreenSort(vm, "operations", SortOrder.DATE_DESC)
    val sortCmp = sort.order.comparator()
    val shown = logs.filter { q.isBlank() || it.oldName.contains(q, true) || it.status.contains(q, true) || it.type.contains(q) }.sortedWith { a, b -> sortCmp.compare(SortKey(a.oldName, a.size, a.timeMs, a.type), SortKey(b.oldName, b.size, b.timeMs, b.type)) }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row { TextButton(onBack) { Text("رجوع") }; Spacer(Modifier.weight(1f)); SortChip(sort); TextButton({ vm.clearLog() }) { Text("مسح السجل") } }
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("بحث في السجل") })
        running?.let { Row(verticalAlignment = Alignment.CenterVertically) { Text("عملية جارية: $it", Modifier.weight(1f)); TextButton({ vm.stopOp() }) { Text("إيقاف") } } }
        msg?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if (shown.isEmpty()) Text("لا توجد عمليات مسجلة بعد.", Modifier.padding(16.dp))
        // TODO: undo for operations where source/destination info allows.
        LazyColumn {
            items(shown, key = { it.id }) { l ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text("${l.type} — ${l.oldName} — ${when (l.status) { "DONE" -> "نجحت"; "SKIPPED" -> "تُجوزت"; "CANCELLED" -> "أُلغيت"; "UNDONE" -> "تم التراجع"; else -> "فشلت" }}")
                    Text("${fmtDate(l.timeMs)} · ${fmtSize(l.size)}" + (l.reason?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                    Text("من: ${l.oldPath}", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    if (l.newPath.isNotEmpty()) Text("إلى: ${l.newPath}", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    if (l.type == "إعادة تسمية" && l.status == "DONE") TextButton({ vm.undoRename(l) }) { Text("تراجع: ${l.newName} ← ${l.oldName}") }
                    HorizontalDivider()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: AppViewModel, mode: ThemeMode, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val roots by vm.roots.collectAsState()
    val confirm by vm.settings.confirmDelete.collectAsState(initial = true)
    val retention by vm.settings.logRetentionDays.collectAsState(initial = 0)
    val backup by vm.settings.backupOnReplace.collectAsState(initial = false)
    val reviewMonths by vm.reviewMonths.collectAsState()
    val crash by vm.crashReports.collectAsState()
    val iconSize by vm.settings.iconSize.collectAsState(initial = 40)
    val gridColumns by vm.settings.gridColumns.collectAsState(initial = 0)
    val trashDays by vm.settings.trashDays.collectAsState(initial = 30)
    val photoMap by vm.settings.photoMapEnabled.collectAsState(initial = false)
    val showThumbs by vm.settings.showThumbs.collectAsState(initial = true)
    var showLicenses by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { TextButton(onBack) { Text("رجوع") }; Text("المظهر", style = MaterialTheme.typography.titleMedium) }
        items(ThemeMode.entries.toList()) { m ->
            Row(Modifier.fillMaxWidth().clickable { scope.launch { vm.settings.setTheme(m) } }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(mode == m, { scope.launch { vm.settings.setTheme(m) } })
                Text(when (m) { ThemeMode.LIGHT -> "نهاري"; ThemeMode.DARK -> "ليلي"; ThemeMode.SYSTEM -> "تلقائي (النظام)" })
            }
        }
        item { Text("المجلدات المضافة", style = MaterialTheme.typography.titleMedium) }
        items(roots.toList()) { r -> Row(verticalAlignment = Alignment.CenterVertically) { Text(r, Modifier.weight(1f), maxLines = 1); TextButton({ vm.removeRoot(r) }) { Text("إزالة") } } }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) { Switch(confirm, { scope.launch { vm.settings.setConfirmDelete(it) } }); Text("  تأكيد قبل حذف الملفات") }
            Text("إيقافه يحذف الملفات المحددة مباشرة. حذف المجلدات يُؤكَّد دائماً.", style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically) { Switch(backup, { scope.launch { vm.settings.setBackupOnReplace(it) } }); Text("  نسخة احتياطية عند الاستبدال") }
            Text("عند التفعيل يُعاد تسمية الملف القديم إلى «.filemind-backup» بدل حذفه.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton({ vm.clearIndexAndRescan() }) { Text("مسح الفهرس المحلي وإعادة الفحص") }
        }
        item {
            Text("حجم الأيقونات", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(32 to "صغير", 40 to "متوسط", 56 to "كبير").forEach { (d, label) -> FilterChip(iconSize == d, { scope.launch { vm.settings.setIconSize(d) } }, { Text(label) }) }
            }
            Text("عدد الأعمدة في الشبكات", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "تلقائي", 2 to "2", 3 to "3", 4 to "4").forEach { (n, label) -> FilterChip(gridColumns == n, { scope.launch { vm.settings.setGridColumns(n) } }, { Text(label) }) }
            }
            Text("يؤثر على المتصفح (القائمة والشبكة) وعلى تصنيفات الشاشة الرئيسية.", style = MaterialTheme.typography.bodySmall)
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) { Switch(showThumbs, { scope.launch { vm.settings.setShowThumbs(it) } }); Text("  إظهار مصغّرات الصور في القوائم") }
            Text("أوقفه إن كان الهاتف بطيئاً أو أردت توفير الذاكرة.", style = MaterialTheme.typography.bodySmall)
        }
        item {
            Text("خريطة الصور (اختيارية)", style = MaterialTheme.typography.titleMedium)
            if (photoMap) {
                Text("مفعّلة. مواقع صورك تُقرأ وتُخزَّن على جهازك فقط ولا تُرسل إلى أي جهة.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton({ vm.disablePhotoMap() }) { Text("إيقاف الخريطة وحذف بيانات الموقع المخزنة") }
            } else Text("مطفأة. تُفعَّل من «عروض ← خريطة الصور» في قوائم الصور بعد موافقتك الصريحة.", style = MaterialTheme.typography.bodySmall)
        }
        item {
            val openModeName by vm.settings.openMode.collectAsState(initial = "ASK")
            Text("طريقة فتح الملفات", style = MaterialTheme.typography.titleMedium)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(OpenMode.entries) { m -> FilterChip(OpenMode.fromName(openModeName) == m, { scope.launch { vm.settings.setOpenMode(m.name) } }, { Text(m.titleAr) }) }
            }
            Text("«اسألني» يعرض خيارات: داخل FileMind (للصور) أو فتح بواسطة تطبيق من النظام أو الافتراضي أو إظهار الملف في مستكشف النظام.", style = MaterialTheme.typography.bodySmall)
        }
        item {
            Text("الأكثر استخداماً (المجلدات)", style = MaterialTheme.typography.titleMedium)
            Text("تظهر في الشاشة الرئيسية خمسة مجلدات تدخلها أكثر من «المجلدات» و«المتصفح». العدّاد محلي على جهازك فقط.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton({ vm.clearUsage() }) { Text("مسح سجل الأكثر استخداماً") }
        }
        item {
            val all by vm.allFilesAccess.collectAsState()
            val ctxA = LocalContext.current
            Text("الوصول لكل الملفات", style = MaterialTheme.typography.titleMedium)
            Text(
                if (all) "مفعّل: تظهر المستندات وAPK والمضغوطات وغيرها مما يحجبه أندرويد عن التطبيقات، ويمكن حذفها مباشرة."
                else "غير مفعّل: يحجب أندرويد 11 فأحدث الملفات غير الوسائط (مستندات، APK، مضغوطات، مخفية). هو إذن حساس يُمنح من إعدادات النظام ويمكنك سحبه في أي وقت.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (android.os.Build.VERSION.SDK_INT >= 30) OutlinedButton({ openAllFilesSettings(ctxA) }) { Text(if (all) "إدارة الإذن" else "تفعيل الوصول لكل الملفات") }
        }
        item {
            Text("سلة المحذوفات", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(7 to "7 أيام", 30 to "30 يوماً", 90 to "90 يوماً", 0 to "بدون سلة").forEach { (d, label) -> FilterChip(trashDays == d, { scope.launch { vm.settings.setTrashDays(d) } }, { Text(label) }) }
            }
            Text("الحذف من المتصفح ومن الملفات داخل مجلداتك الممنوحة يُنقل إلى السلة ويمكن استرجاعه. «بدون سلة» يعيد الحذف النهائي.", style = MaterialTheme.typography.bodySmall)
        }
        item {
            Text("فترة «تحتاج مراجعة»", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 3, 6, 12, 24).forEach { m -> FilterChip(reviewMonths == m, { scope.launch { vm.settings.setReviewMonths(m) } }, { Text("$m أشهر") }) }
            }
            Text("تُحسب من تاريخ التعديل فقط، ولا يعني ذلك أن الملف غير ضروري.", style = MaterialTheme.typography.bodySmall)
        }
        item {
            Text("الاحتفاظ بسجل العمليات", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "دائماً", 30 to "30 يوم", 90 to "90 يوم", 365 to "سنة").forEach { (d, label) ->
                    FilterChip(retention == d, { scope.launch { vm.settings.setLogRetention(d) } }, { Text(label) })
                }
            }
            Text("يُحذف السجل القديم فقط عند فتح التطبيق، ولا تُحذف ملفاتك أبداً.", style = MaterialTheme.typography.bodySmall)
        }
        item {
            Text("الخصوصية", style = MaterialTheme.typography.titleMedium)
            Text("الفهرسة والبحث والسجل تتم محلياً على جهازك. لا تُرفع أسماء الملفات أو محتوياتها. الإعلانات (إن فُعّلت) تعالجها مكتبة Start.io وفق سياستها.")
            Text("الأوامر الصوتية تستخدم خدمة التعرف الصوتي في نظام جهازك؛ قد يعالج الصوت (لا الملفات) عبر الإنترنت حسب الجهاز. لا تُنفَّذ أي عملية تغيّر الملفات من الصوت دون تأكيد.")
            Row(verticalAlignment = Alignment.CenterVertically) { Switch(crash, { vm.setCrashReports(it) }); Text("  إرسال تقارير الأعطال (Firebase Crashlytics)") }
            Text("معطّل افتراضياً. عند تفعيله تُرسل عند حدوث عطل معلومات تقنية فقط (نوع الجهاز والنظام وسجل العطل ومعرّف تثبيت)، دون أسماء ملفاتك أو محتوياتها.", style = MaterialTheme.typography.bodySmall)
            Text("حالة Start.io: " + if (AdsManager.isConfigured) "مهيّأ" else "غير مهيّأ (أضف startio.appId في local.properties)")
            Text("الإصدار ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            TextButton({ vm.deepRescan(); vm.message.value = "بدأ الفحص العميق: يقرأ كل المجلدات من جديد وقد يستغرق وقتاً." }) { Text("فحص عميق (يعيد قراءة كل المجلدات)") }
            val linkCtx = androidx.compose.ui.platform.LocalContext.current
            TextButton({ runCatching { linkCtx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(AppLinks.PRIVACY_URL))) } }) { Text("سياسة الخصوصية") }
            TextButton({ runCatching { linkCtx.startActivity(android.content.Intent(android.content.Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:" + AppLinks.SUPPORT_EMAIL))) } }) { Text("مراسلة المطوّر") }
            if (BuildConfig.DEBUG) TextButton({
                (linkCtx as? android.app.Activity)?.let { AdsManager.showInterstitial(it) }
                vm.message.value = "طُلب عرض إعلان تجريبي. إن لم يظهر خلال ثوانٍ: تأكد من الإنترنت، ثم أعد المحاولة (أول طلب قد يحتاج تحميل الإعلان)."
            }) { Text("🧪 إعلان تجريبي الآن (نسخة الاختبار فقط)") }
            TextButton({ showLicenses = true }) { Text("تراخيص المكتبات المستخدمة") }
            if (showLicenses) AlertDialog(
                onDismissRequest = { showLicenses = false },
                title = { Text("تراخيص المكتبات") },
                text = { Text(LicensesText.TEXT, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
                confirmButton = { TextButton({ showLicenses = false }) { Text("إغلاق") } },
            )
        }
    }
}
