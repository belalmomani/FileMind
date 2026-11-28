package com.filemind.smartmanager.ui

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.WindowManager
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.filemind.smartmanager.AppViewModel
import com.filemind.smartmanager.core.*
import com.filemind.smartmanager.data.Biometrics
import com.filemind.smartmanager.data.VaultManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun vaultTmp(ctx: Context) = File(ctx.cacheDir, "vault_tmp")

private fun addUris(ctx: Context, uris: List<Uri>): String {
    val store = VaultManager.get(ctx); val cr = ctx.contentResolver
    var ok = 0; var fail = 0; var origDeleted = 0
    for (u in uris) {
        val name = cr.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "ملف"
        try {
            cr.openInputStream(u)!!.use { store.add(name, u.toString(), it, System.currentTimeMillis()) }
            ok++
            if (runCatching { DocumentsContract.deleteDocument(cr, u) }.getOrDefault(false)) origDeleted++
        } catch (e: Exception) { fail++ }
    }
    return "أُضيف $ok ملف إلى الخزنة" + (if (fail > 0) " وفشل $fail" else "") +
        (if (ok > origDeleted) " — لم يُحذف الأصل لـ ${ok - origDeleted} ملف؛ احذفه أنت بعد التأكد" else " وحُذف الأصل")
}

/** Decrypts into Download/FileMind-Restored (no storage permission needed: MediaStore creates the file). */
private fun exportItem(ctx: Context, item: VaultStore.Item): Boolean {
    if (Build.VERSION.SDK_INT < 29) return false
    val cr = ctx.contentResolver
    val ext = item.name.substringAfterLast('.', "").lowercase()
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
        put(MediaStore.MediaColumns.MIME_TYPE, MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream")
        put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/FileMind-Restored")
    }
    val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
    return try {
        cr.openOutputStream(uri)!!.buffered().use { VaultManager.get(ctx).open(item, it) }
        true
    } catch (e: Exception) { runCatching { cr.delete(uri, null, null) }; false }
}

/** Private vault: files are encrypted inside the app; the screen opens only with the fingerprint / device lock, hides itself from screenshots and the recents view, and locks again when the app goes to the background. */
@Composable
fun VaultScreen(vm: AppViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val scope = rememberCoroutineScope()
    var unlocked by remember { mutableStateOf(false) }
    var vaultItems by remember { mutableStateOf<List<VaultStore.Item>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<VaultStore.Item?>(null) }
    var confirmExport by remember { mutableStateOf<VaultStore.Item?>(null) }

    fun reload() {
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { VaultManager.get(ctx).list() } }
            vaultItems = r.getOrDefault(emptyList())
            r.exceptionOrNull()?.let { status = "تعذر قراءة الخزنة: ${it.message}" }
        }
    }

    DisposableEffect(Unit) {
        runCatching { vaultTmp(ctx).deleteRecursively() }
        activity?.window?.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        val owner = ctx as? LifecycleOwner
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) unlocked = false }
        owner?.lifecycle?.addObserver(obs)
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            owner?.lifecycle?.removeObserver(obs)
            runCatching { vaultTmp(ctx).deleteRecursively() }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            busy = true
            status = withContext(Dispatchers.IO) { addUris(ctx, uris) }
            busy = false; reload()
        }
    }

    fun unlock() {
        val a = activity ?: return
        Biometrics.authenticate(a, "افتح الخزنة الخاصة", { unlocked = true; status = null; reload() }, { status = it })
    }

    fun openItem(it: VaultStore.Item) {
        scope.launch {
            busy = true
            val f = withContext(Dispatchers.IO) {
                runCatching {
                    val d = File(vaultTmp(ctx), it.id).apply { mkdirs() }
                    val out = File(d, it.name.filter { c -> c != '/' && c != '\\' }.ifEmpty { "file" })
                    out.outputStream().buffered().use { o -> VaultManager.get(ctx).open(it, o) }
                    out
                }.getOrNull()
            }
            busy = false
            if (f != null) vm.requestOpen(f.toURI().toString()) else status = "تعذر فتح الملف"
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onBack) { Text("رجوع") }
            Text("🔒 الخزنة الخاصة", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            if (unlocked) TextButton({ unlocked = false }) { Text("قفل") }
        }
        status?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
        if (busy) { Text("جارٍ التشفير/فك التشفير…"); LinearProgressIndicator(Modifier.fillMaxWidth()) }

        if (!unlocked) {
            Text("ملفاتك الحساسة مشفّرة داخل التطبيق (AES-256) ولا تُفتح إلا ببصمتك أو رمز القفل. لا تظهر في المعرض ولا في أي تطبيق آخر، ولا تُلتقط الشاشة هنا.")
            Button({ unlock() }) { Text("🔓 افتح الخزنة") }
            Text("تنبيه: إن حذفت التطبيق أو مسحت بياناته فُقدت ملفات الخزنة نهائياً ولا يمكن استرجاعها.", style = MaterialTheme.typography.bodySmall)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ picker.launch(arrayOf("*/*")) }, enabled = !busy) { Text("＋ إضافة ملفات") }
            }
            Text("للإضافة من «الذاكرة» حدّد ملفات واضغط «🔒 خزنة». يُحذف الأصل بعد التحقق من سلامة النسخة المشفّرة.", style = MaterialTheme.typography.bodySmall)
            if (vaultItems.isEmpty()) Text("الخزنة فارغة.") else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(vaultItems, key = { it.id }) { it ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(it.name, maxLines = 1)
                            Text(fmtSize(it.size) + " · " + fmtDate(it.addedMs), style = MaterialTheme.typography.bodySmall)
                            Row {
                                TextButton({ openItem(it) }, enabled = !busy) { Text("فتح") }
                                TextButton({ confirmExport = it }, enabled = !busy) { Text("إخراج") }
                                TextButton({ confirmDelete = it }, enabled = !busy) { Text("حذف", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }

    confirmDelete?.let { it ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null }, title = { Text("حذف «${it.name}» نهائياً؟") },
            text = { Text("يُحذف من الخزنة ولا يمكن استرجاعه.") },
            confirmButton = { TextButton({ confirmDelete = null; scope.launch { withContext(Dispatchers.IO) { runCatching { VaultManager.get(ctx).remove(it) } }; reload() } }) { Text("حذف", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ confirmDelete = null }) { Text("إلغاء") } },
        )
    }
    confirmExport?.let { it ->
        AlertDialog(
            onDismissRequest = { confirmExport = null }, title = { Text("إخراج «${it.name}» من الخزنة؟") },
            text = { Text(if (Build.VERSION.SDK_INT >= 29) "يُفك تشفيره إلى Download/FileMind-Restored ثم يُحذف من الخزنة." else "الإخراج يتطلب أندرويد 10 أو أحدث.") },
            confirmButton = {
                TextButton({
                    confirmExport = null
                    scope.launch {
                        busy = true
                        val ok = withContext(Dispatchers.IO) { exportItem(ctx, it) && runCatching { VaultManager.get(ctx).remove(it) }.isSuccess }
                        busy = false; status = if (ok) "أُخرج إلى Download/FileMind-Restored" else "تعذر الإخراج؛ بقي الملف في الخزنة"; reload()
                    }
                }) { Text("إخراج") }
            },
            dismissButton = { TextButton({ confirmExport = null }) { Text("إلغاء") } },
        )
    }
}
