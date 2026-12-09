package com.example.familydns.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.example.familydns.R
import com.example.familydns.data.PrefsManager
import com.example.familydns.dns.DohResolver
import com.example.familydns.model.DnsQueryLog
import com.example.familydns.model.DnsServer
import com.example.familydns.ui.MainActivity
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class FamilyDnsVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.example.familydns.START"
        const val ACTION_STOP = "com.example.familydns.STOP"
        const val ACTION_PAUSE = "com.example.familydns.PAUSE"
        const val EXTRA_PAUSE_MINUTES = "extra_pause_minutes"

        private const val CHANNEL_ID = "family_dns_channel"
        private const val NOTIFICATION_ID = 101

        val isRunning = AtomicBoolean(false)
        val isPaused = AtomicBoolean(false)
        val totalQueries = AtomicInteger(0)
        val blockedQueries = AtomicInteger(0)
        val lastLatencyMs = AtomicLong(0L)
        val recentLogs = ConcurrentLinkedDeque<DnsQueryLog>()
    }

    private var vpnInterface: ParcelFileDescriptor? = null
    private var workerThread: Thread? = null
    private val executor: ExecutorService = Executors.newFixedThreadPool(8)
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var prefs: PrefsManager

    override fun onCreate() {
        super.onCreate()
        prefs = PrefsManager(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpn()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                val mins = intent.getIntExtra(EXTRA_PAUSE_MINUTES, 5)
                pauseVpn(mins)
                return START_STICKY
            }
            else -> {
                isPaused.set(false)
                startForeground(NOTIFICATION_ID, createNotification())
                startVpn()
                return START_STICKY
            }
        }
    }

    private fun pauseVpn(minutes: Int) {
        isPaused.set(true)
        stopTunOnly()
        mainHandler.postDelayed({
            if (isPaused.get()) {
                isPaused.set(false)
                startVpn()
            }
        }, minutes * 60_000L)
    }

    private fun startVpn() {
        if (isRunning.get()) return

        val builder = Builder()
            .setSession("Family DNS")
            .addAddress("10.0.0.2", 32)
            .addDnsServer("10.0.0.1")
            .addRoute("10.0.0.1", 32)
            .setMtu(1500)

        try {
            builder.addDisallowedApplication(packageName)
            prefs.bypassedPackages.forEach { pkg ->
                try {
                    builder.addDisallowedApplication(pkg)
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }

        vpnInterface = builder.establish() ?: return
        isRunning.set(true)

        val activeServer = prefs.getSelectedServer()
        val primaryResolver = DohResolver(activeServer.dohUrl, activeServer.bootstrapIps)
        val fallbackServer = DnsServer.BUILTIN_SERVERS.firstOrNull { it.id != activeServer.id }
            ?: DnsServer.BUILTIN_SERVERS.first()
        val fallbackResolver = DohResolver(fallbackServer.dohUrl, fallbackServer.bootstrapIps)

        val fd = vpnInterface!!.fileDescriptor
        workerThread = Thread {
            val input = FileInputStream(fd)
            val output = FileOutputStream(fd)
            val buffer = ByteArray(32767)

            while (isRunning.get()) {
                val length = try {
                    input.read(buffer)
                } catch (_: Exception) {
                    -1
                }
                if (length <= 0) {
                    if (!isRunning.get()) break
                    continue
                }
                val packet = buffer.copyOf(length)
                executor.execute {
                    handlePacket(packet, primaryResolver, fallbackResolver, output)
                }
            }
        }.apply { start() }
    }

    private fun handlePacket(
        packet: ByteArray,
        primaryResolver: DohResolver,
        fallbackResolver: DohResolver,
        output: FileOutputStream
    ) {
        if (packet.size < 28) return
        val version = (packet[0].toInt() shr 4) and 0xF
        if (version != 4) return

        val ipHeaderLen = (packet[0].toInt() and 0xF) * 4
        val protocol = packet[9].toInt() and 0xFF
        if (protocol != 17 || packet.size < ipHeaderLen + 8) return

        val dstPort = ((packet[ipHeaderLen + 2].toInt() and 0xFF) shl 8) or
            (packet[ipHeaderLen + 3].toInt() and 0xFF)
        if (dstPort != 53) return

        val dnsQuery = packet.copyOfRange(ipHeaderLen + 8, packet.size)
        val domain = DohResolver.extractDomainName(dnsQuery)
        val start = SystemClock.elapsedRealtime()

        val isAllowed = prefs.allowlist.any { domain == it || domain.endsWith(".$it") }
        val isLocallyBlocked = !isAllowed && prefs.denylist.any { domain == it || domain.endsWith(".$it") }

        val dnsResponse: ByteArray?
        val wasBlocked: Boolean

        if (isLocallyBlocked) {
            dnsResponse = DohResolver.buildNxDomainResponse(dnsQuery)
            wasBlocked = true
        } else {
            var resolved = primaryResolver.resolve(dnsQuery)
            if (resolved == null && prefs.autoFailover) {
                resolved = fallbackResolver.resolve(dnsQuery)
            }
            dnsResponse = resolved
            wasBlocked = resolved != null && (resolved[3].toInt() and 0x0F) == 3
        }

        if (dnsResponse == null) return

        val elapsed = SystemClock.elapsedRealtime() - start
        totalQueries.incrementAndGet()
        if (wasBlocked) blockedQueries.incrementAndGet()
        lastLatencyMs.set(elapsed)

        recentLogs.addFirst(DnsQueryLog(System.currentTimeMillis(), domain, wasBlocked, elapsed))
        while (recentLogs.size > 100) recentLogs.pollLast()

        val responsePacket = buildUdpResponsePacket(packet, ipHeaderLen, dnsResponse)
        synchronized(output) {
            try {
                output.write(responsePacket)
            } catch (_: Exception) {
            }
        }
    }

    private fun buildUdpResponsePacket(
        request: ByteArray,
        ipHeaderLen: Int,
        dnsResponse: ByteArray
    ): ByteArray {
        val totalLen = ipHeaderLen + 8 + dnsResponse.size
        val out = ByteArray(totalLen)
        System.arraycopy(request, 0, out, 0, ipHeaderLen)
        System.arraycopy(request, 16, out, 12, 4)
        System.arraycopy(request, 12, out, 16, 4)

        out[2] = ((totalLen shr 8) and 0xFF).toByte()
        out[3] = (totalLen and 0xFF).toByte()
        out[10] = 0
        out[11] = 0
        val ipChecksum = computeChecksum(out, 0, ipHeaderLen)
        out[10] = ((ipChecksum shr 8) and 0xFF).toByte()
        out[11] = (ipChecksum and 0xFF).toByte()

        out[ipHeaderLen] = request[ipHeaderLen + 2]
        out[ipHeaderLen + 1] = request[ipHeaderLen + 3]
        out[ipHeaderLen + 2] = request[ipHeaderLen]
        out[ipHeaderLen + 3] = request[ipHeaderLen + 1]

        val udpLen = 8 + dnsResponse.size
        out[ipHeaderLen + 4] = ((udpLen shr 8) and 0xFF).toByte()
        out[ipHeaderLen + 5] = (udpLen and 0xFF).toByte()
        out[ipHeaderLen + 6] = 0
        out[ipHeaderLen + 7] = 0

        System.arraycopy(dnsResponse, 0, out, ipHeaderLen + 8, dnsResponse.size)
        return out
    }

    private fun computeChecksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0
        var i = offset
        while (i < offset + length) {
            val word = ((data[i].toInt() and 0xFF) shl 8) or
                (if (i + 1 < offset + length) data[i + 1].toInt() and 0xFF else 0)
            sum += word
            if ((sum and 0xFFFF0000.toInt()) != 0) {
                sum = (sum and 0xFFFF) + (sum ushr 16)
            }
            i += 2
        }
        while ((sum ushr 16) != 0) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        return sum.inv() and 0xFFFF
    }

    private fun createNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }

        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, FamilyDnsVpnService::class.java).apply { action = ACTION_STOP }, PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(prefs.getSelectedServer().name)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.action_stop), stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun stopTunOnly() {
        isRunning.set(false)
        workerThread?.interrupt()
        workerThread = null
        try {
            vpnInterface?.close()
        } catch (_: Exception) {
        }
        vpnInterface = null
    }

    private fun stopVpn() {
        isPaused.set(false)
        mainHandler.removeCallbacksAndMessages(null)
        stopTunOnly()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopVpn()
        executor.shutdownNow()
        super.onDestroy()
    }
}
