package com.filemind.smartmanager.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.filemind.smartmanager.AppViewModel
import com.filemind.smartmanager.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val OLD_MONTHS = 6

/** WhatsApp storage in one place. Every "review" opens the normal file list (select, preview, delete to the bin), so nothing is removed unseen. */
@Composable
fun WhatsAppScreen(vm: AppViewModel, openCustom: (String, (FileEntry, Long) -> Boolean) -> Unit, onBack: () -> Unit) {
    val files by vm.files.collectAsState()
    val res by produceState<WhatsAppCleaner.Result?>(null, files) {
        value = withContext(Dispatchers.Default) { WhatsAppCleaner.analyze(files, System.currentTimeMillis(), OLD_MONTHS) }
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { TextButton(onBack) { Text("رجوع") }; Text("💬 تنظيف واتساب", style = MaterialTheme.typography.titleLarge) }
        val r = res
        when {
            r == null -> item { Text("جارٍ التحليل…") }
            r.count == 0 -> item {
                Text("لا توجد وسائط واتساب في الفهرس. على أندرويد 11 وما فوق فعّل «الوصول إلى كل الملفات» ثم اضغط «فحص» في الرئيسية.")
            }
            else -> {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("واتساب يشغل ${fmtSize(r.bytes)} في ${r.count} ملف", style = MaterialTheme.typography.titleMedium)
                            Text("لا يُحذف شيء قبل أن تراجع القائمة وتؤكد. المحذوف ينتقل إلى السلة إن أمكن.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (r.oldCount > 0) item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("أقدم من $OLD_MONTHS أشهر: ${r.oldCount} ملف · ${fmtSize(r.oldBytes)}", Modifier.weight(1f))
                        TextButton({ openCustom("واتساب — أقدم من $OLD_MONTHS أشهر") { e, now -> WhatsAppCleaner.isOld(e, now, OLD_MONTHS) } }) { Text("مراجعة") }
                    }
                }
                if (r.sentCount > 0) item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("ما أرسلتَه أنت (نسخ موجودة عند غيرك): ${r.sentCount} ملف · ${fmtSize(r.sentBytes)}", Modifier.weight(1f))
                        TextButton({ openCustom("واتساب — ما أرسلته") { e, _ -> WhatsAppCleaner.isSent(e) } }) { Text("مراجعة") }
                    }
                }
                item { HorizontalDivider() }
                items(r.groups, key = { it.key }) { g ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${g.title}: ${g.count} ملف · ${fmtSize(g.bytes)}", Modifier.weight(1f))
                        TextButton({ openCustom("واتساب — ${g.title}") { e, _ -> WhatsAppCleaner.inGroup(e, g.key) } }) { Text("مراجعة") }
                    }
                }
            }
        }
    }
}
