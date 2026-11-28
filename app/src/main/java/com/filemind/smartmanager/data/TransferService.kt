package com.filemind.smartmanager.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.storage.StorageManager
import com.filemind.smartmanager.MainActivity
import com.filemind.smartmanager.core.TransferHttpServer
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

object TransferState {
    data class Info(val running: Boolean = false, val pin: String = "", val port: Int = 0, val urls: List<String> = emptyList())
    val info = MutableStateFlow(Info())
}

/**
 * Keeps the computer-transfer web server alive while the app is in the background (foreground service of type dataSync, with a
 * permanent notification and a Stop button). Android 15 stops dataSync services after ~6 hours; onTimeout then shuts the server down cleanly.
 */
class TransferService : Service() {
    private var server: TransferHttpServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { shutdown(); stopSelf(); return START_NOT_STICKY }
        if (server == null) start()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) { shutdown(); stopSelf() }

    override fun onDestroy() { shutdown(); super.onDestroy() }

    private fun start() {
        foreground("جارٍ التشغيل…")
        val pin = (100000 + SecureRandom().nextInt(900000)).toString()
        val srv = TransferHttpServer({ roots() }, pin)
        val port = try { srv.start(8080) } catch (e: Exception) { try { srv.start(0) } catch (e2: Exception) { stopSelf(); return } }
        server = srv
        val urls = lanUrls(port)
        TransferState.info.value = TransferState.Info(true, pin, port, urls)
        foreground(urls.firstOrNull() ?: "http://localhost:$port")
    }

    private fun shutdown() {
        server?.stop(); server = null
        TransferState.info.value = TransferState.Info()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    private fun roots(): List<File> {
        val out = ArrayList<File>()
        out += Environment.getExternalStorageDirectory()
        if (Build.VERSION.SDK_INT >= 30) runCatching {
            val sm = getSystemService(Context.STORAGE_SERVICE) as StorageManager
            for (v in sm.storageVolumes) { val d = v.directory ?: continue; if (v.isRemovable && v.state == Environment.MEDIA_MOUNTED) out += d }
        }
        return out
    }

    private fun lanUrls(port: Int): List<String> {
        val out = ArrayList<String>()
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (a in ni.inetAddresses.toList()) {
                    if (a is Inet4Address && !a.isLoopbackAddress) {
                        val tag = when {
                            ni.name.startsWith("rndis") || ni.name.startsWith("usb") || ni.name.startsWith("ncm") -> "كيبل USB (Tethering)"
                            ni.name.startsWith("wlan") -> "Wi-Fi"
                            else -> ni.name
                        }
                        out += "http://${a.hostAddress}:$port  ($tag)"
                    }
                }
            }
        } catch (e: Exception) { }
        return out
    }

    private fun foreground(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "نقل الملفات للكمبيوتر", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, TransferService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("نقل الملفات للكمبيوتر يعمل").setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_upload).setOngoing(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(0, "إيقاف", stop).build()).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(NOTIF_ID, n)
    }

    companion object {
        const val ACTION_STOP = "com.filemind.smartmanager.TRANSFER_STOP"
        private const val CHANNEL = "transfer"
        private const val NOTIF_ID = 4711
    }
}
