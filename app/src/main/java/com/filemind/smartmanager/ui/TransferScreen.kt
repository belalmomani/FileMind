package com.filemind.smartmanager.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.filemind.smartmanager.data.TransferService
import com.filemind.smartmanager.data.TransferState

/** Turns the phone into a small web page for the computer (Wi-Fi, USB tethering or adb): browse, download and upload. Runs in the background as a foreground service. */
@Composable
fun TransferScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val st by TransferState.info.collectAsState()
    var granted by remember { mutableStateOf(Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) }
    DisposableEffect(ctx) {
        val owner = ctx as? LifecycleOwner
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) granted = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager() }
        owner?.lifecycle?.addObserver(obs)
        onDispose { owner?.lifecycle?.removeObserver(obs) }
    }
    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextButton(onBack) { Text("رجوع") }
        Text("💻 نقل الملفات للكمبيوتر", style = MaterialTheme.typography.titleLarge)
        Text("يحوّل هاتفك إلى صفحة ويب تفتحها من متصفح الكمبيوتر: تتصفح ملفات الهاتف ومجلداته، وتنزّل ملفاً أو مجلداً كاملاً (ZIP) منه، وترفع إليه ملفات أو مجلداً كاملاً بهيكله. يعمل في الخلفية مع إشعار دائم فيه زر «إيقاف». لا يحذف ولا يكتب فوق أي ملف، ولا يصل إلى Android/data.")

        if (!granted) {
            Text("يحتاج «الوصول إلى كل الملفات» ليتصفح الكمبيوتر ملفاتك.", color = MaterialTheme.colorScheme.error)
            Button({ openAllFilesSettings(ctx) }) { Text("فتح إعدادات الإذن") }
        } else if (!st.running) {
            Button({
                if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notif.launch(Manifest.permission.POST_NOTIFICATIONS)
                ContextCompat.startForegroundService(ctx, Intent(ctx, TransferService::class.java))
            }) { Text("▶ تشغيل") }
        } else {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("الرمز (اكتبه في المتصفح)", style = MaterialTheme.typography.labelMedium)
                Text(st.pin, style = MaterialTheme.typography.displaySmall)
                Text("العناوين", style = MaterialTheme.typography.labelMedium)
                if (st.urls.isEmpty()) Text("لا توجد شبكة ظاهرة. فعّل Wi-Fi أو «مشاركة الإنترنت عبر USB»، أو استخدم adb كما في الأسفل.")
                st.urls.forEach { Text(it) }
                Text("أو عبر كيبل بنفق adb: adb forward tcp:${st.port} tcp:${st.port} ثم افتح http://localhost:${st.port}", style = MaterialTheme.typography.bodySmall)
            } }
            Button({ ctx.startService(Intent(ctx, TransferService::class.java).setAction(TransferService.ACTION_STOP)) }) { Text("⏹ إيقاف") }
        }

        Text("بالكيبل (بدون واي فاي):", style = MaterialTheme.typography.titleSmall)
        Text("١) وصّل الهاتف بالكمبيوتر بكيبل USB.  ٢) من إعدادات الهاتف شغّل «مشاركة الإنترنت عبر USB» (USB tethering).  ٣) شغّل الخدمة هنا وافتح في المتصفح العنوان المكتوب بجانبه «كيبل USB».", style = MaterialTheme.typography.bodySmall)
        Text("بالواي فاي: الهاتف والكمبيوتر على الشبكة نفسها، وافتح العنوان المكتوب بجانبه «Wi-Fi».", style = MaterialTheme.typography.bodySmall)
        Text("⚠ أي شخص يعرف الرمز وعلى نفس الشبكة يستطيع الوصول إلى ملفاتك. لا تشغّله على شبكة عامة، وأوقفه عند الانتهاء. تتوقف الخدمة تلقائياً بعد نحو 6 ساعات على أندرويد 15.", style = MaterialTheme.typography.bodySmall)
    }
}
