package com.gvigniter.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.gvigniter.app.MainActivity
import com.gvigniter.app.R
import com.gvigniter.app.core.XrayConfigBuilder
import com.gvigniter.app.core.XrayEngine
import com.gvigniter.app.model.RegionCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Android 15–18 compliant specialUse Foreground VpnService.
 * Activated ONLY in "Direct Pre-Hop Mode (No GV)" (e.g. India / Turkey or user manual override).
 */
class PreHopVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.gvigniter.app.action.START_DIRECT_VPN"
        const val ACTION_STOP = "com.gvigniter.app.action.STOP_DIRECT_VPN"
        const val EXTRA_NODE_URI = "extra_node_uri"
        const val EXTRA_BOOTSTRAP_URI = "extra_bootstrap_uri"
        const val EXTRA_REGION_CODE = "extra_region_code"

        private const val CHANNEL_ID = "gv_igniter_direct_vpn"
        private const val NOTIFICATION_ID = 1008

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var vpnInterface: ParcelFileDescriptor? = null

    override fun onCreate() {
        super.onCreate()
        XrayEngine.ensureInitialized(applicationContext)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTunnel()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val rawUri = intent.getStringExtra(EXTRA_NODE_URI).orEmpty()
                val bootstrapUri = intent.getStringExtra(EXTRA_BOOTSTRAP_URI).orEmpty()
                val region = RegionCode.fromCode(intent.getStringExtra(EXTRA_REGION_CODE).orEmpty())
                    ?: RegionCode.IN
                startForegroundCompat(buildNotification("${region.cnName} (${region.code}) 纯前置直连运行中"))

                val node = XrayConfigBuilder.parseNodeUri(rawUri, fallbackRegion = region, isPrivate = true)
                if (node == null) {
                    stopTunnel()
                    return START_NOT_STICKY
                }

                serviceScope.launch {
                    establishAndRun(node.region, rawUri, bootstrapUri)
                }
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun establishAndRun(region: RegionCode, rawUri: String, bootstrapUri: String) {
        val node = XrayConfigBuilder.parseNodeUri(rawUri, fallbackRegion = region, isPrivate = true)
            ?: run {
                stopTunnel()
                return
            }
        val bootstrapNode = if (bootstrapUri.isNotBlank()) {
            XrayConfigBuilder.parseNodeUri(bootstrapUri, fallbackRegion = RegionCode.US, isPrivate = true)
        } else null

        runCatching { vpnInterface?.close() }
        vpnInterface = null

        val builder = Builder()
            .setSession("GV 点火器 · ${region.cnName}直连")
            .setMtu(1500)
            .addAddress("10.26.0.1", 30)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("1.1.1.1")
            // Exclude own package so Xray outbound sockets use physical network directly without loops
            .addDisallowedApplication(packageName)

        val pfd = builder.establish()
        if (pfd == null) {
            stopTunnel()
            return
        }
        vpnInterface = pfd
        _isRunning.value = true

        // Pass detached or raw fd to Xray v26 built-in TUN inbound
        val res = XrayEngine.startTunProxy(node, pfd.fd, bootstrapNode = bootstrapNode)
        if (res.isFailure) {
            stopTunnel()
        }
    }

    override fun onRevoke() {
        stopTunnel()
        super.onRevoke()
    }

    private fun stopTunnel() {
        _isRunning.value = false
        serviceScope.launch {
            XrayEngine.stop()
            runCatching { vpnInterface?.close() }
            vpnInterface = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        _isRunning.value = false
        runCatching { vpnInterface?.close() }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "纯前置直连服务",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "仅在印度/土耳其等不跳 Google VPN 的纯前置直连模式下运行"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, PreHopVpnService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_bolt)
            .setContentTitle("GV 点火器 · 纯前置直连")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(0, "断开直连", stopIntent)
            .build()
    }
}
