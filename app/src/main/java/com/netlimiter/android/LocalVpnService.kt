package com.netlimiter.android

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import androidx.core.app.NotificationCompat
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer

class LocalVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null
    @Volatile private var isRunning = false
    private var workerThread: Thread? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP_VPN") {
            stopVpn()
            return START_NOT_STICKY
        }

        if (!isRunning) {
            startForegroundNotification()
            startVpn()
        }
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val channelId = "netlimiter_vpn_channel"
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "NetLimiter Traffic Control",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("NetLimiter Pro نشط")
            .setContentText("يتم مراقبة وتحديد سرعة التطبيقات بدقة")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setOngoing(true)
            .build()

        startForeground(1, notification)
    }

    private fun startVpn() {
        val builder = Builder()
            .setSession("NetLimiterPro")
            .addAddress("10.0.0.2", 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("8.8.8.8")
            .setMtu(1500)

        try {
            builder.addDisallowedApplication(packageName)
        } catch (_: Exception) {}

        vpnInterface = builder.establish() ?: return
        isRunning = true

        workerThread = Thread {
            val fd = vpnInterface?.fileDescriptor ?: return@Thread
            val input = FileInputStream(fd)
            val output = FileOutputStream(fd)
            val packet = ByteBuffer.allocate(32767)
            val cm = getSystemService(ConnectivityManager::class.java)

            while (isRunning) {
                try {
                    val length = input.read(packet.array())
                    if (length > 0) {
                        packet.limit(length)
                        val uid = resolvePacketUid(packet, length, cm)
                        val action = TrafficEngine.processPacket(uid, length, true)

                        if (action >= 0) {
                            if (action > 0) Thread.sleep(action)
                            output.write(packet.array(), 0, length)
                        }
                        packet.clear()
                    } else {
                        Thread.sleep(5)
                    }
                } catch (_: Exception) {
                    if (!isRunning) break
                }
            }
        }.apply { start() }
    }

    private fun resolvePacketUid(buffer: ByteBuffer, length: Int, cm: ConnectivityManager): Int {
        if (length < 20) return -1
        val version = (buffer.get(0).toInt() shr 4) and 0xF
        if (version != 4) return -1

        val protocol = buffer.get(9).toInt() and 0xFF
        if (protocol != OsConstants.IPPROTO_TCP && protocol != OsConstants.IPPROTO_UDP) return -1

        val ihl = (buffer.get(0).toInt() and 0xF) * 4
        if (length < ihl + 8) return -1

        val srcBytes = ByteArray(4)
        val dstBytes = ByteArray(4)
        buffer.position(12)
        buffer.get(srcBytes)
        buffer.get(dstBytes)

        val srcPort = ((buffer.get(ihl).toInt() and 0xFF) shl 8) or (buffer.get(ihl + 1).toInt() and 0xFF)
        val dstPort = ((buffer.get(ihl + 2).toInt() and 0xFF) shl 8) or (buffer.get(ihl + 3).toInt() and 0xFF)

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cm.getConnectionOwnerUid(
                    protocol,
                    InetSocketAddress(InetAddress.getByAddress(srcBytes), srcPort),
                    InetSocketAddress(InetAddress.getByAddress(dstBytes), dstPort)
                )
            } else {
                -1
            }
        } catch (_: Exception) {
            -1
        }
    }

    private fun stopVpn() {
        isRunning = false
        workerThread?.interrupt()
        try {
            vpnInterface?.close()
        } catch (_: Exception) {}
        vpnInterface = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopVpn()
        super.onDestroy()
    }
}
