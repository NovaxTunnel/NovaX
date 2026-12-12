package app.novax.client.core

import java.util.Locale

data class Profile(
    val id: String,
    val name: String,
    val link: String,          // original share link, or the full Xray JSON for type == "json"
    val type: String,          // vless | vmess | trojan | ss | wireguard | json (Xray) | clash (Mihomo) | singbox
    val address: String,
    val port: Int,
    val subId: String? = null,
)

data class PingQuality(
    val latencyMs: Long,
    val jitterMs: Long,
    val packetLossPercent: Int,
    val successfulSamples: Int,
) {
    /** Lower scores indicate a faster, steadier, more reliable endpoint. */
    val score: Double
        get() = if (latencyMs <= 0) Double.MAX_VALUE
        else latencyMs + jitterMs.coerceAtLeast(0) * 1.5 + packetLossPercent * 8.0
}

data class Subscription(val id: String, val name: String, val url: String)

data class SubscriptionInfo(
    val uploadBytes: Long,
    val downloadBytes: Long,
    val totalBytes: Long?,
    val expireAtEpochSeconds: Long?,
) {
    val usedBytes: Long
        get() {
            val upload = uploadBytes.coerceAtLeast(0)
            val download = downloadBytes.coerceAtLeast(0)
            return if (Long.MAX_VALUE - upload < download) Long.MAX_VALUE else upload + download
        }
}

data class AppSettings(
    val fragment: Boolean = false,
    val fragPackets: String = "tlshello",
    val fragLength: String = "10-20",
    val fragInterval: String = "10-20",
    val cleanIp: String = "",
    val sniOverride: String = "",
    val fingerprint: String = "chrome",
    val allowInsecure: Boolean = false,
    val mtu: Int = 1500,
    val ipv6: Boolean = false,
    val mux: Boolean = false,
    val remoteDns: String = "https://1.1.1.1/dns-query",
    val bypassLan: Boolean = true,
    val bypassIran: Boolean = false,
    val perAppMode: Int = 0,   // 0 off, 1 only selected, 2 bypass selected
    val apps: Set<String> = emptySet(),
    // ---- bridge (dual-config) ----
    val bridgeOn: Boolean = false,
    val bridgeLink: String = "",       // share link / profile link of the good, non-Cloudflare config
    val bridgeMode: Int = 0,           // 0 split, 1 chain, 2 balanced (best-ping outbound)
    val bridgeDns: Boolean = true,     // DNS lookups go through the bridge
    val bridgeUdp: Boolean = false,     // non-QUIC UDP (calls, games) through the bridge
    val bridgeFallback: Boolean = false,// if Cloudflare dies, traffic moves to the bridge automatically
    val bridgeDomains: String = "",    // extra domains forced through the bridge, comma/newline separated
    // ---- extras ----
    val blockQuic: Boolean = true,
    val blockAds: Boolean = false,
    val sniffing: Boolean = true,
    val muxConcurrency: Int = 8,
    val logLevel: String = "warning",
    val sortByPing: Boolean = true,
    val autoBest: Boolean = false,     // pick the lowest-ping server before connecting
    val realPing: Boolean = true,      // real delay through the core (falls back to TCP)
    val pingUrl: String = "https://www.gstatic.com/generate_204",
    val autoReconnect: Boolean = true,
    val notifSpeed: Boolean = true,
    val domesticDns: String = "178.22.122.100",
    val directDomains: String = "",
    val blockDomains: String = "",
    val theme: Int = 0,
    val glow: Boolean = true,
    val paletteStyle: Int = 2, // 1 monochrome, 2 dual-tone, 3 tri-tone
    val buttonColors: Map<String, Long> = emptyMap(),
)

fun splitList(s: String): List<String> =
    s.split(',', '\n', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }

sealed interface VpnState {
    data object Disconnected : VpnState
    data object Connecting : VpnState
    data object Connected : VpnState
    data class Error(val message: String) : VpnState
}

/** Parsed share-link, protocol independent. */
data class Spec(
    val type: String,
    val name: String,
    val address: String,
    val port: Int,
    val id: String = "",              // uuid or password
    val method: String = "",          // shadowsocks cipher
    val flow: String = "",
    val enc: String = "none",
    val alterId: Int = 0,
    val vmessSecurity: String = "auto",
    val network: String = "tcp",
    val security: String = "none",
    val host: String = "",
    val path: String = "",            // ws/httpupgrade/xhttp path, or grpc serviceName
    val sni: String = "",
    val fp: String = "",
    val alpn: String = "",
    val mode: String = "",
    val pbk: String = "",
    val sid: String = "",
    val spx: String = "",
    val allowInsecure: Boolean = false,
    // WireGuard (type == "wireguard"); the private key is kept in [id]
    val wgAddress: String = "",
    val wgPublicKey: String = "",
    val wgPsk: String = "",
    val wgMtu: String = "",
    val wgReserved: String = "",
    val wgKeepAlive: String = "",
    val wgAllowed: String = "",
)

fun fmtBytes(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024L * 1024 -> String.format(Locale.US, "%.1f KB", b / 1024.0)
    b < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", b / 1048576.0)
    else -> String.format(Locale.US, "%.2f GB", b / 1073741824.0)
}

fun fmtDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
}
