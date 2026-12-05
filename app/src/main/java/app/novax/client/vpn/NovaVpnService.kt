package app.novax.client.vpn

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.SystemClock
import android.os.ParcelFileDescriptor
import android.system.Os
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.novax.client.MainActivity
import app.novax.client.R
import app.novax.client.core.*
import app.novax.client.data.Store
import kotlinx.coroutines.*

class NovaVpnService : VpnService() {

    companion object {
        const val ACTION_START = "app.novax.client.START"
        const val ACTION_STOP = "app.novax.client.STOP"
        private const val CH = "novax_vpn"
        private const val NID = 1

        fun start(ctx: Context) = ContextCompat.startForegroundService(
            ctx, Intent(ctx, NovaVpnService::class.java).setAction(ACTION_START))

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, NovaVpnService::class.java).setAction(ACTION_STOP))
        }
    }

    private var tun: ParcelFileDescriptor? = null
    private var coreFd = -1
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var starting: Job? = null
    private var statsJob: Job? = null
    @Volatile private var stopping = false
    private var retries = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            startForegroundCompat(getString(R.string.disconnecting))
            shutdown(); return START_NOT_STICKY
        }
        stopping = false
        retries = 0
        startForegroundCompat(getString(R.string.connecting))
        starting?.cancel()
        starting = scope.launch { connect() }
        return START_NOT_STICKY
    }

    private suspend fun connect() {
        Store.vpn.value = VpnState.Connecting
        try {
            cleanupCore()
            val st = Store.settings.value
            if (st.autoBest && Store.selectedProfile()?.type !in setOf("clash", "singbox")) {
                if (Store.pings.value.isEmpty()) runCatching { withTimeout(15000) { Store.pingAll() } }
                Store.bestProfile()?.let { Store.select(it.id) }
            }
            val profile = Store.selectedProfile() ?: error("No server selected")
            val isMihomo = profile.type == "clash"
            val isSingBox = profile.type == "singbox"
            // Xray owns the TUN in both cases. For a Clash YAML it forwards everything to the
            // Mihomo child process, which then applies the YAML's groups and rules.
            CoreBridge.init(applicationContext)
            val cfg = if (isMihomo) {
                val port = MihomoBridge.start(applicationContext, profile.link, CoreBridge.assetsDir(this))
                ConfigBuilder.buildForMihomo(port, st)
            } else if (isSingBox) {
                val port = SingBoxBridge.start(applicationContext, profile.link)
                ConfigBuilder.buildForMihomo(port, st)
            } else {
                ConfigBuilder.build(profile, st, CoreBridge.assetsDir(this))
            }
            currentCoroutineContext().ensureActive()
            val pfd = buildTun(st, mihomo = false) ?: error("VPN permission was revoked")
            tun = pfd
            coreFd = pfd.dup().detachFd()
            currentCoroutineContext().ensureActive()
            CoreBridge.start(cfg, coreFd)
            Store.connectedSince.value = System.currentTimeMillis()
            Store.total.value = 0L to 0L
            Store.outboundTraffic.value = emptyMap()
            Store.vpn.value = VpnState.Connected
            retries = 0
            val label = if (st.bridgeOn && st.bridgeLink.isNotBlank()) "${profile.name} ⇄ bridge" else profile.name
            startStats(label, st.notifSpeed, st.bridgeOn && st.bridgeLink.isNotBlank(), st.bridgeMode, isMihomo || isSingBox)
        } catch (e: CancellationException) {
            cleanupCore(); throw e
        } catch (e: Throwable) {
            Log.e("NovaX", "connect failed", e)
            cleanupCore()
            val st = Store.settings.value
            if (!stopping && st.autoReconnect && retries < 2) {
                retries++
                delay(1500)
                if (!stopping) { connect(); return }
            }
            Store.vpn.value = VpnState.Error(describeFailure(e, Store.selectedProfile()?.type in setOf("clash", "singbox")))
            finish()
        }
    }

    /** Full cause chain so the Home screen shows what actually failed instead of a bare class name. */
    private fun describeFailure(e: Throwable, mihomo: Boolean): String {
        val chain = generateSequence(e) { t -> t.cause?.takeIf { it !== t } }.take(4).toList()
        val text = chain.joinToString(" ← ") { t ->
            val m = t.message?.takeIf { it.isNotBlank() }
            if (m != null) "${t.javaClass.simpleName}: $m" else t.javaClass.simpleName
        }
        val nativeMissing = chain.any {
            it is UnsatisfiedLinkError || it is NoClassDefFoundError || it is ClassNotFoundException
        }
        return if (mihomo && nativeMissing) "هستهٔ جانبی (Mihomo / sing-box) اجرا نشد — $text" else text
    }

    private fun buildTun(st: AppSettings, mihomo: Boolean): ParcelFileDescriptor? {
        val b = Builder().setSession("NovaX").setMtu(st.mtu)
            .addAddress("10.10.14.1", 30).addRoute("0.0.0.0", 0)
        if (mihomo) b.addDnsServer("10.10.14.2")
        else b.addDnsServer("1.1.1.1").addDnsServer("8.8.8.8")
        if (st.ipv6) {
            b.addAddress("fd10:14::1", 126).addRoute("::", 0)
            b.addDnsServer(if (mihomo) "fd10:14::2" else "2606:4700:4700::1111")
        }
        if (Build.VERSION.SDK_INT >= 29) b.setMetered(false)
        if (st.perAppMode == 1 && st.apps.isNotEmpty()) {
            st.apps.forEach { runCatching { b.addAllowedApplication(it) } }
        } else {
            if (st.perAppMode == 2) st.apps.forEach { runCatching { b.addDisallowedApplication(it) } }
            runCatching { b.addDisallowedApplication(packageName) }
        }
        b.setConfigureIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        return b.establish()
    }

    private fun startStats(name: String, showSpeed: Boolean, bridgeEnabled: Boolean, bridgeMode: Int, mihomo: Boolean) {
        statsJob?.cancel()
        statsJob = scope.launch {
            val totals = mutableMapOf<String, Pair<Long, Long>>()
            var lastMihomo = 0L to 0L
            val nm = getSystemService(NotificationManager::class.java)
            var lastSampleAt = SystemClock.elapsedRealtime()
            while (isActive) {
                delay(1000)
                if (stopping) break

                // Xray's own per-outbound counters; each query returns and resets the interval counters.
                // Measure the real interval because coroutine scheduling is not guaranteed to be exact.
                val sampledAt = SystemClock.elapsedRealtime()
                val elapsedMs = (sampledAt - lastSampleAt).coerceAtLeast(1L)
                lastSampleAt = sampledAt
                val delta: Map<String, Pair<Long, Long>>
                val up: Long
                val down: Long
                if (mihomo) {
                    val current = if (SingBoxBridge.isRunning()) SingBoxBridge.queryTrafficTotal() else MihomoBridge.queryTrafficTotal()
                    up = (current.first - lastMihomo.first).coerceAtLeast(0L)
                    down = (current.second - lastMihomo.second).coerceAtLeast(0L)
                    lastMihomo = current
                    delta = emptyMap()
                } else {
                    delta = CoreBridge.queryOutboundTrafficStats()
                    val proxyDelta = delta["proxy"] ?: (0L to 0L)
                    val bridgeDelta = delta["bridge"] ?: (0L to 0L)
                    val directDelta = delta["direct"] ?: (0L to 0L)
                    // In chain mode bridge is the transport layer for proxy, so do not count it twice.
                    up = proxyDelta.first + directDelta.first +
                        if (bridgeEnabled && bridgeMode != 1) bridgeDelta.first else 0L
                    down = proxyDelta.second + directDelta.second +
                        if (bridgeEnabled && bridgeMode != 1) bridgeDelta.second else 0L
                }
                delta.forEach { (tag, bytes) ->
                    val old = totals[tag] ?: (0L to 0L)
                    totals[tag] = (old.first + bytes.first) to (old.second + bytes.second)
                }
                Store.outboundTraffic.value = totals.toMap()

                // Session totals use raw bytes; live speed is normalized by the measured sample interval.
                val upSpeed = (up.toDouble() * 1000.0 / elapsedMs).toLong().coerceAtLeast(0L)
                val downSpeed = (down.toDouble() * 1000.0 / elapsedMs).toLong().coerceAtLeast(0L)
                Store.speed.value = upSpeed to downSpeed
                val previous = Store.total.value
                Store.total.value = (previous.first + up) to (previous.second + down)

                if (!stopping && isActive) {
                    val text = if (showSpeed) "$name   ↓ ${fmtBytes(downSpeed)}/s   ↑ ${fmtBytes(upSpeed)}/s" else name
                    nm.notify(NID, notif(text))
                }
            }
        }
    }

    /** Stops the core and closes every descriptor of the TUN, so Android removes the VPN key icon. */
    private fun cleanupCore() {
        statsJob?.cancel()
        statsJob = null
        CoreBridge.stop()
        MihomoBridge.stop()
        SingBoxBridge.stop()
        runCatching { tun?.close() }
        tun = null
        val fd = coreFd
        coreFd = -1
        if (fd >= 0) {
            // The core normally closes its copy; if it didn't, close it ourselves —
            // but only if that number still points at the tun device.
            runCatching {
                val target = Os.readlink("/proc/self/fd/$fd")
                if (target.contains("tun")) ParcelFileDescriptor.adoptFd(fd).close()
            }
        }
    }

    private fun finish() {
        Store.speed.value = 0L to 0L
        Store.total.value = 0L to 0L
        Store.outboundTraffic.value = emptyMap()
        Store.connectedSince.value = 0L
        stopForeground(STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java).cancel(NID)
        stopSelf()
    }

    private fun shutdown() {
        stopping = true
        starting?.cancel()
        scope.launch {
            starting?.join()
            cleanupCore()
            Store.vpn.value = VpnState.Disconnected
            finish()
        }
    }

    // Removing the app task from Recents should stop the VPN service as well.
    // Otherwise its foreground notification and tunnel can outlive the app UI.
    override fun onTaskRemoved(rootIntent: Intent?) {
        shutdown()
        super.onTaskRemoved(rootIntent)
    }

    override fun onRevoke() { shutdown() }

    override fun onDestroy() {
        stopping = true
        cleanupCore()
        scope.cancel()
        getSystemService(NotificationManager::class.java).cancel(NID)
        Store.speed.value = 0L to 0L
        Store.total.value = 0L to 0L
        Store.outboundTraffic.value = emptyMap()
        Store.connectedSince.value = 0L
        if (Store.vpn.value !is VpnState.Error) Store.vpn.value = VpnState.Disconnected
        super.onDestroy()
    }

    // ---------- notification ----------
    private fun startForegroundCompat(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "VPN", NotificationManager.IMPORTANCE_LOW))
        ServiceCompat.startForeground(this, NID, notif(text),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
    }

    private fun notif(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1,
            Intent(this, NovaVpnService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .addAction(0, getString(R.string.notif_disconnect), stop)
            .build()
    }
}
