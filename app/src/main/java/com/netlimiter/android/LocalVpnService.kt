package com.netlimiter.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.*
import java.io.FileInputStream
import java.nio.ByteBuffer

class LocalVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var isRunning = false

    companion object {
        val blockedPackages = mutableSetOf<String>()
        var instance: LocalVpnService? = null
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP_VPN") {
            stopVpn()
            return START_NOT_STICKY
        }
        if (!isRunning) {
            startForeground(101, buildNotification())
            isRunning = true
            restartVpnInterface()
        }
        return START_STICKY
    }

    fun restartVpnInterface() {
        try {
            vpnInterface?.close()
            val builder = Builder()
                .setSession("NetLimiter Pro")
                .addAddress("10.0.0.2", 32)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("8.8.8.8")
                .setBlocking(true)

            if (blockedPackages.isEmpty()) {
                // إذا لم تضغط خطأ (❌) على أي تطبيق، تعمل كل التطبيقات بصورة طبيعية
                val pm = packageManager
                val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
                for (app in apps) {
                    try {
                        builder.addDisallowedApplication(app.packageName)
                    } catch (_: Exception) {}
                }
            } else {
                // إدخال التطبيقات التي عليها علامة خطأ (❌) فقط لإيقافها
                for (pkg in blockedPackages) {
                    try {
                        builder.addAllowedApplication(pkg)
                    } catch (_: Exception) {}
                }
            }

            vpnInterface = builder.establish()
            startPacketDropperLoop()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun startPacketDropperLoop() {
        val pfd = vpnInterface ?: return
        serviceScope.launch {
            val inputStream = FileInputStream(pfd.fileDescriptor)
            val buffer = ByteBuffer.allocate(32767)
            try {
                while (isRunning && vpnInterface == pfd) {
                    val length = inputStream.read(buffer.array())
                    if (length > 0) {
                        buffer.clear()
                    } else {
                        delay(25)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun stopVpn() {
        isRunning = false
        try {
            vpnInterface?.close()
            vpnInterface = null
        } catch (_: Exception) {}
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        instance = null
        stopVpn()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "netlimiter_vpn",
                "NetLimiter Traffic Control",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, "netlimiter_vpn")
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("NetLimiter Pro نشط")
            .setContentText("التطبيقات تعمل بصورة طبيعية — القواعد مفعّلة")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .build()
    }
}
