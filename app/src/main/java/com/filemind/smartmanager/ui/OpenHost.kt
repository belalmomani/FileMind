package com.filemind.smartmanager.ui

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.filemind.smartmanager.AppViewModel
import com.filemind.smartmanager.OpenRequest
import com.filemind.smartmanager.core.FileEntry
import com.filemind.smartmanager.core.OpenAction
import com.filemind.smartmanager.data.ImageHasher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Hosts the "open with" sheet and FileMind's built-in image viewer. Placed once in MainActivity so every screen can open files the same way. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenHost(vm: AppViewModel) {
    val req by vm.openRequest.collectAsState()
    val viewing by vm.viewerImage.collectAsState()
    val viewingVideo by vm.viewerVideo.collectAsState()
    val trashDays by vm.settings.trashDays.collectAsState(initial = 30)
    val deleter = rememberDeleter(vm) { }
    var confirmDel by remember { mutableStateOf<FileEntry?>(null) }
    fun entryFor(path: String): FileEntry? = vm.files.value.firstOrNull { it.path == path }
    confirmDel?.let { e ->
        AlertDialog(
            onDismissRequest = { confirmDel = null },
            title = { Text("حذف «${e.name}»؟") },
            text = { Text(if (trashDays > 0) "سيُنقل إلى السلة إن أمكن، وإلا يُحذف بعد تأكيد النظام." else "الحذف نهائي ولا يمكن التراجع عنه.") },
            confirmButton = { TextButton({ confirmDel = null; deleter(listOf(e)) }) { Text("حذف", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ confirmDel = null }) { Text("إلغاء") } },
        )
    }
    req?.let { r ->
        var keep by remember(r.path) { mutableStateOf(false) }
        ModalBottomSheet(onDismissRequest = { vm.openRequest.value = null }) {
            Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Text("فتح: ${r.name}", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.titleSmall, maxLines = 2)
                @Composable fun option(glyph: String, label: String, action: OpenAction) {
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.perform(action, r, keep) }.padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) { Text(glyph, Modifier.width(36.dp)); Text(label) }
                }
                if (r.isImage || r.isVideo) option(if (r.isVideo) "🎬" else "🖼️", "عرض داخل FileMind", OpenAction.INTERNAL)
                option("📂", "فتح بواسطة… (اختيار تطبيق)", OpenAction.CHOOSER)
                option("▶️", "فتح بالتطبيق الافتراضي", OpenAction.DEFAULT)
                option("🗂️", "إظهار في مستكشف النظام", OpenAction.EXPLORER)
                entryFor(r.path)?.let { e ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.openRequest.value = null; confirmDel = e }.padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) { Text("🗑️", Modifier.width(36.dp)); Text("حذف", color = MaterialTheme.colorScheme.error) }
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Row(Modifier.fillMaxWidth().clickable { keep = !keep }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(keep, { keep = it })
                    Text("تذكّر اختياري (يمكن تغييره من الإعدادات)", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    viewing?.let { r -> ImageViewer(r, onClose = { vm.viewerImage.value = null }, onOpenWith = { vm.viewerImage.value = null; vm.perform(OpenAction.CHOOSER, r, false) },
        onDelete = entryFor(r.path)?.let { e -> { vm.viewerImage.value = null; confirmDel = e } }) }
    viewingVideo?.let { r -> VideoViewer(r, onClose = { vm.viewerVideo.value = null }, onOpenWith = { vm.viewerVideo.value = null; vm.perform(OpenAction.CHOOSER, r, false) },
        onDelete = entryFor(r.path)?.let { e -> { vm.viewerVideo.value = null; confirmDel = e } }) }
}

/** Full-screen image viewer: pinch to zoom, drag to move. For more options use "open with". */
@Composable
private fun ImageViewer(r: OpenRequest, onClose: () -> Unit, onOpenWith: () -> Unit, onDelete: (() -> Unit)? = null) {
    val cr = LocalContext.current.contentResolver
    val bmp by produceState<ImageBitmap?>(null, r.path) { value = withContext(Dispatchers.IO) { ImageHasher.thumbnail(cr, Uri.parse(r.path), 1024)?.asImageBitmap() } }
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val b = bmp
            if (b == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
            else Image(
                b, null,
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 6f)
                            offset = if (scale == 1f) Offset.Zero else offset + pan
                        }
                    }
                    .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
                contentScale = ContentScale.Fit,
            )
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClose) { Text("✕ إغلاق", color = Color.White) }
                Spacer(Modifier.weight(1f))
                TextButton(onOpenWith) { Text("فتح بواسطة…", color = Color.White) }
                onDelete?.let { d -> TextButton(d) { Text("🗑️ حذف", color = Color.White) } }
            }
            Text(r.name, Modifier.align(Alignment.BottomCenter).padding(12.dp), color = Color.White, maxLines = 1, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun clock(ms: Int): String { val t = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(t / 60, t % 60) }

/** Built-in video player (Android's own VideoView: no extra library). Plays what the phone's codecs support; "open with…" is always one tap away. */
@Composable
private fun VideoViewer(r: OpenRequest, onClose: () -> Unit, onOpenWith: () -> Unit, onDelete: (() -> Unit)? = null) {
    val holder = remember { arrayOfNulls<android.widget.VideoView>(1) }
    var playing by remember { mutableStateOf(true) }
    var pos by remember { mutableStateOf(0) }
    var dur by remember { mutableStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            holder[0]?.let { v -> runCatching { pos = v.currentPosition; dur = v.duration.coerceAtLeast(0); playing = v.isPlaying } }
            delay(400)
        }
    }
    DisposableEffect(Unit) { onDispose { runCatching { holder[0]?.stopPlayback() } } }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            androidx.compose.ui.viewinterop.AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { c ->
                    val frame = android.widget.FrameLayout(c)
                    val vv = android.widget.VideoView(c)
                    vv.keepScreenOn = true
                    frame.addView(vv, android.widget.FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.Gravity.CENTER))
                    vv.setOnPreparedListener { dur = vv.duration.coerceAtLeast(0); vv.start() }
                    vv.setOnErrorListener { _, _, _ -> failed = true; true }
                    vv.setOnCompletionListener { playing = false }
                    val u = Uri.parse(r.path)
                    if (u.scheme == "file") vv.setVideoPath(u.path) else vv.setVideoURI(u)
                    holder[0] = vv
                    frame
                },
            )
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClose) { Text("✕ إغلاق", color = Color.White) }
                Spacer(Modifier.weight(1f))
                TextButton(onOpenWith) { Text("فتح بواسطة…", color = Color.White) }
                onDelete?.let { d -> TextButton(d) { Text("🗑️ حذف", color = Color.White) } }
            }
            if (failed) Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("تعذر تشغيل هذا الفيديو داخل التطبيق (الصيغة غير مدعومة في جهازك).", color = Color.White)
                Button(onOpenWith) { Text("فتح بواسطة تطبيق آخر") }
            } else Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(r.name, color = Color.White, maxLines = 1, style = MaterialTheme.typography.bodySmall)
                if (dur > 0) Slider(
                    value = pos.coerceIn(0, dur).toFloat(),
                    onValueChange = { v -> pos = v.toInt(); holder[0]?.seekTo(v.toInt()) },
                    valueRange = 0f..dur.toFloat(),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(clock(pos) + " / " + clock(dur), color = Color.White, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.weight(1f))
                    TextButton({ holder[0]?.let { v -> v.seekTo((v.currentPosition - 10_000).coerceAtLeast(0)) } }) { Text("⏪ 10", color = Color.White) }
                    TextButton({ holder[0]?.let { v -> if (v.isPlaying) { v.pause(); playing = false } else { v.start(); playing = true } } }) { Text(if (playing) "⏸ إيقاف" else "▶ تشغيل", color = Color.White) }
                    TextButton({ holder[0]?.let { v -> v.seekTo((v.currentPosition + 10_000).coerceAtMost(v.duration)) } }) { Text("10 ⏩", color = Color.White) }
                }
            }
        }
    }
}
