package com.filemind.smartmanager.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.filemind.smartmanager.AppViewModel
import com.filemind.smartmanager.core.*

private const val SHOT_DAYS = 30

private fun isOldScreenshot(e: FileEntry, now: Long) =
    e.type == FileType.IMAGE && e.modifiedMs != null && now - e.modifiedMs > SHOT_DAYS * DAY_MS &&
        (e.parent.contains("screenshot", ignoreCase = true) || e.parent.contains("لقطات") || e.name.startsWith("Screenshot", ignoreCase = true))

/** One place for everything that clutters a photo library. Each card opens a normal list where you review, select and delete (to the bin). */
@Composable
fun PhotoCleanerScreen(
    vm: AppViewModel, openDuplicates: () -> Unit, openSimilar: () -> Unit,
    openCustom: (String, (FileEntry, Long) -> Boolean) -> Unit, onBack: () -> Unit,
) {
    val files by vm.files.collectAsState()
    val blur by vm.blurPaths.collectAsState()
    val progress by vm.blurProgress.collectAsState()
    val shots by produceState(0 to 0L, files) {
        val now = System.currentTimeMillis()
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            var n = 0; var b = 0L
            for (e in files) if (isOldScreenshot(e, now)) { n++; b += e.size }
            n to b
        }
    }
    val photos = remember(files) { files.count { it.type == FileType.IMAGE } }

    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { TextButton(onBack) { Text("رجوع") }; Text("🖼️ تنظيف الصور", style = MaterialTheme.typography.titleLarge) }
        item { Text("في فهرسك $photos صورة. لا يُحذف شيء قبل أن تراجع القائمة وتؤكد، والمحذوف ينتقل إلى السلة إن أمكن.", style = MaterialTheme.typography.bodySmall) }
        item {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("صور مكررة تماماً", style = MaterialTheme.typography.titleMedium)
                Text("نسخ متطابقة بايت ببايت؛ تحتفظ بواحدة وتحذف الباقي.", style = MaterialTheme.typography.bodySmall)
                TextButton(openDuplicates) { Text("افتح المكررات") }
            } }
        }
        item {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("لقطات متشابهة", style = MaterialTheme.typography.titleMedium)
                Text("صور شبه متطابقة (سلسلة لقطات لنفس المشهد)؛ احتفظ بأفضلها.", style = MaterialTheme.typography.bodySmall)
                TextButton(openSimilar) { Text("افتح المتشابهة") }
            } }
        }
        item {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("لقطات شاشة قديمة (أقدم من $SHOT_DAYS يوماً)", style = MaterialTheme.typography.titleMedium)
                Text("${shots.first} صورة · ${fmtSize(shots.second)}", style = MaterialTheme.typography.bodySmall)
                if (shots.first > 0) TextButton({ openCustom("لقطات شاشة قديمة") { e, now -> isOldScreenshot(e, now) } }) { Text("مراجعة") }
            } }
        }
        item {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("صور مشوّشة أو سوداء", style = MaterialTheme.typography.titleMedium)
                Text("يفحص التطبيق أحدث 2500 صورة على جهازك فقط (دون رفع شيء). قد يخطئ مع الصور الداكنة أو البسيطة، لذلك راجعها قبل الحذف.", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ vm.scanBlurry() }, enabled = progress?.startsWith("جارٍ") != true) { Text(if (blur.isEmpty() && progress == null) "ابدأ الفحص" else "أعد الفحص") }
                    if (blur.isNotEmpty()) TextButton({ val set = blur; openCustom("صور مشوّشة محتملة") { e, _ -> e.path in set } }) { Text("مراجعة (${blur.size})") }
                }
                progress?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            } }
        }
    }
}
