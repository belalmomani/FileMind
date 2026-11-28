package com.filemind.smartmanager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.filemind.smartmanager.ads.AdsManager
import com.filemind.smartmanager.core.Category
import com.filemind.smartmanager.core.FileFilter
import com.filemind.smartmanager.data.ThemeMode
import com.filemind.smartmanager.ui.*

sealed interface Screen {
    data object Home : Screen
    data object Folders : Screen
    data object Ops : Screen
    data object Settings : Screen
    data object Storage : Screen
    data object Organizer : Screen
    data object Duplicates : Screen
    data object Archives : Screen
    data object Timeline : Screen
    data object Similar : Screen
    data object Compare : Screen
    data object Browser : Screen
    data object Explorer : Screen
    data object WhatsApp : Screen
    data object Vault : Screen
    data object PhotoClean : Screen
    data object Transfer : Screen
    data object Trash : Screen
    data object Wall : Screen
    data object TimeMachine : Screen
    data object Colors : Screen
    data object PhotoMap : Screen
    data class Files(val key: String, val title: String, val category: Category?, val filter: FileFilter?, val folder: String? = null, val custom: ((com.filemind.smartmanager.core.FileEntry, Long) -> Boolean)? = null) : Screen
}

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onResume() {
        super.onResume()
        vm.refreshAllFilesAccess()   // the user may have just granted or removed "all files access" in system settings
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LocalCrashLog.install(this)
        runCatching { java.io.File(cacheDir, "vault_tmp").deleteRecursively() }   // decrypted vault previews never survive an app start
        AdsManager.init(this)
        AdsManager.appStartMs = System.currentTimeMillis()
        setContent {
            val mode by vm.settings.themeMode.collectAsState(initial = ThemeMode.SYSTEM)
            val conflict by vm.conflict.collectAsState()
            val opRunning by vm.opProgress.collectAsState()
            var crashText by remember { mutableStateOf(LocalCrashLog.read(this@MainActivity)) }
            // The stack is saved as strings (see ScreenCodec) so it survives the system killing the app in the background.
            val stack = rememberSaveable(
                saver = Saver<SnapshotStateList<Screen>, List<String>>(
                    save = { l -> l.mapNotNull { ScreenCodec.encode(it) } },
                    restore = { saved -> mutableStateListOf<Screen>(Screen.Home).also { l -> saved.mapNotNull { ScreenCodec.decode(it) }.filter { it != Screen.Home }.forEach { l.add(it) } } },
                )
            ) { mutableStateListOf<Screen>(Screen.Home) }
            fun push(s: Screen) { stack.add(s) }
            fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
            BackHandler(stack.size > 1) { pop() }
            val needAllFiles by vm.needAllFilesForDelete.collectAsState()
            if (needAllFiles) AlertDialog(
                onDismissRequest = { vm.needAllFilesForDelete.value = false },
                title = { Text("لحذف هذا الملف") },
                text = { Text("يمنع أندرويد التطبيقات من حذف هذا النوع من الملفات (فيديو MKV أو مستند أو غيره) إلا بإذن «الوصول إلى كل الملفات». فعّله مرة واحدة فيعمل الحذف في كل أنحاء التطبيق دون إضافة مجلدات، ثم أعد المحاولة.") },
                confirmButton = { TextButton({ vm.needAllFilesForDelete.value = false; openAllFilesSettings(this@MainActivity) }) { Text("فتح الإعدادات") } },
                dismissButton = { TextButton({ vm.needAllFilesForDelete.value = false }) { Text("لاحقاً") } },
            )
            var lastStackSize by remember { mutableStateOf(1) }
            var enteredAt by remember { mutableStateOf(System.currentTimeMillis()) }
            LaunchedEffect(stack.size) {
                // Natural pause: the user used a screen for a while and is now back at the home screen (never after a quick back-press).
                val now = System.currentTimeMillis()
                if (stack.size == 1 && lastStackSize > 1) vm.maybeShowAd(this@MainActivity, now - enteredAt)
                if (stack.size > lastStackSize) enteredAt = now
                lastStackSize = stack.size
            }

            androidx.compose.runtime.CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                FileMindTheme(mode) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.fillMaxSize().statusBarsPadding()) {
                        Box(Modifier.weight(1f)) {
                        when (val s = stack.last()) {
                            Screen.Home -> HomeScreen(vm,
                                openCategory = { c ->
                                    if (c == Category.STALE) {
                                        val m = vm.reviewMonths.value
                                        push(Screen.Files("CAT_STALE_$m", "تحتاج مراجعة — منذ $m أشهر", c, null,
                                            custom = { e, now -> e.modifiedMs != null && now - e.modifiedMs > m * 30L * com.filemind.smartmanager.core.DAY_MS }))
                                    } else push(Screen.Files("CAT_${c.name}", c.titleAr, c, null))
                                },
                                openQuery = { text, f -> push(Screen.Files("ASK_$text", "نتيجة: $text", null, f)) },
                                openFolders = { push(Screen.Folders) }, openTrash = { push(Screen.Trash) }, openOps = { push(Screen.Ops) }, openSettings = { push(Screen.Settings) },
                                openStorage = { push(Screen.Storage) }, openOrganizer = { push(Screen.Organizer) }, openDuplicates = { push(Screen.Duplicates) }, openArchives = { push(Screen.Archives) }, openTimeline = { push(Screen.Timeline) }, openCompare = { push(Screen.Compare) }, openBrowser = { push(Screen.Browser) }, openExplorer = { push(Screen.Explorer) }, openWhatsApp = { push(Screen.WhatsApp) },
                                openVault = { push(Screen.Vault) }, openPhotoClean = { push(Screen.PhotoClean) }, openTransfer = { push(Screen.Transfer) })
                            Screen.Folders -> FoldersScreen(vm, onOpen = { p -> push(Screen.Files("FOLDER_$p", p, null, FileFilter(folderContains = p), p)) }, onBack = ::pop)
                            Screen.Ops -> OperationsScreen(vm, ::pop)
                            Screen.Settings -> SettingsScreen(vm, mode, ::pop)
                            Screen.Storage -> StorageScreen(vm, openType = { t -> push(Screen.Files("TYPE_${t.name}", t.name, null, com.filemind.smartmanager.core.FileFilter(types = setOf(t)))) }, openFolder = { p -> push(Screen.Files("FOLDER_$p", p, null, com.filemind.smartmanager.core.FileFilter(folderContains = p), p)) }, onBack = ::pop)
                            Screen.Organizer -> OrganizerScreen(vm, ::pop)
                            Screen.Duplicates -> DuplicatesScreen(vm, ::pop, openSimilar = { push(Screen.Similar) })
                            Screen.Similar -> SimilarImagesScreen(vm, ::pop)
                            Screen.Compare -> CompareScreen(vm, ::pop)
                            Screen.Browser -> BrowserScreen(vm, ::pop)
                            Screen.Explorer -> ExplorerScreen(vm, ::pop)
                            Screen.Vault -> VaultScreen(vm, ::pop)
                            Screen.PhotoClean -> PhotoCleanerScreen(vm, openDuplicates = { push(Screen.Duplicates) }, openSimilar = { push(Screen.Similar) },
                                openCustom = { t, pred -> push(Screen.Files("PC_$t", t, null, null, custom = pred)) }, onBack = ::pop)
                            Screen.Transfer -> TransferScreen(::pop)
                            Screen.WhatsApp -> WhatsAppScreen(vm, openCustom = { t, pred -> push(Screen.Files("WA_$t", t, null, null, custom = pred)) }, onBack = ::pop)
                            Screen.Trash -> TrashScreen(vm, ::pop)
                            Screen.Wall -> PhotoWallScreen(vm, ::pop)
                            Screen.TimeMachine -> PhotoTimeMachineScreen(vm, ::pop)
                            Screen.Colors -> ColorExplorerScreen(vm, ::pop)
                            Screen.PhotoMap -> PhotoMapScreen(vm, ::pop)
                            Screen.Archives -> ArchivesScreen(vm, ::pop)
                            Screen.Timeline -> TimelineScreen(vm, openMonth = { t, pred -> push(Screen.Files("TL_$t", t, null, null, custom = pred)) }, onBack = ::pop)
                            is Screen.Files -> FileListScreen(vm, s.title, s.key,
                                base = s.custom ?: s.category?.test ?: { _, _ -> true }, initial = s.filter, onBack = ::pop, openWall = { push(Screen.Wall) }, openTime = { push(Screen.TimeMachine) }, openColors = { push(Screen.Colors) }, openMap = { push(Screen.PhotoMap) })
                        }
                        }
                        }
                    }
                    conflict?.let { c -> ConflictDialog(c) { d, all -> vm.answerConflict(d, all) } }
                    OpenHost(vm)
                    crashText?.let { txt ->
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = {},
                            title = { androidx.compose.material3.Text("توقف التطبيق في المرة السابقة") },
                            text = {
                                Column(Modifier.verticalScroll(rememberScrollState())) {
                                    androidx.compose.material3.Text("هذا سجل محلي على جهازك فقط ولا يُرسل تلقائياً. شاركه لإصلاح العطل (قد يحوي أسماء ملفات).")
                                    androidx.compose.material3.Text(txt.take(1500), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                                }
                            },
                            confirmButton = {
                                androidx.compose.material3.TextButton({
                                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, txt)
                                    startActivity(android.content.Intent.createChooser(send, "مشاركة سجل العطل"))
                                }) { androidx.compose.material3.Text("مشاركة") }
                            },
                            dismissButton = {
                                androidx.compose.material3.TextButton({ LocalCrashLog.clear(this@MainActivity); crashText = null }) { androidx.compose.material3.Text("تجاهل") }
                            },
                        )
                    }
                }
            }
        }
    }
}
