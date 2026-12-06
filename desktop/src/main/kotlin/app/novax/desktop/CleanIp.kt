package app.novax.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import kotlin.random.Random

internal class IpResult(val ip: String, val pingMs: Long, val verified: Boolean, val colo: String = "")

/** Free Cloudflare "clean IP" scanner + tester that works from the user's own network. */
internal object CleanIp {
    // Official Cloudflare IPv4 ranges (base, prefix length).
    private val CIDRS = listOf(
        "173.245.48.0" to 20, "103.21.244.0" to 22, "103.22.200.0" to 22, "103.31.4.0" to 22,
        "141.101.64.0" to 18, "108.162.192.0" to 18, "190.93.240.0" to 20, "188.114.96.0" to 20,
        "197.234.240.0" to 22, "198.41.128.0" to 17, "162.158.0.0" to 15, "104.16.0.0" to 13,
        "104.24.0.0" to 14, "172.64.0.0" to 13, "131.0.72.0" to 22, "162.159.0.0" to 16,
    )

    private fun toLong(ip: String): Long = ip.split('.').fold(0L) { a, b -> a * 256 + b.toLong() }
    private fun toIp(v: Long) = "${(v shr 24) and 255}.${(v shr 16) and 255}.${(v shr 8) and 255}.${v and 255}"

    private fun randomIp(): String {
        // weight bigger ranges more, so we really cover "everywhere"
        val (base, len) = CIDRS.random()
        val size = 1L shl (32 - len)
        return toIp(toLong(base) + 1 + Random.nextLong(size - 2))
    }

    private fun tcp(ip: String, port: Int, timeout: Int): Long = try {
        val t0 = System.nanoTime()
        Socket().use { it.connect(InetSocketAddress(ip, port), timeout) }
        (System.nanoTime() - t0) / 1_000_000
    } catch (_: Exception) { -1 }

    /** Returns colo (e.g. "FRA") when the IP really answers like Cloudflare, else "". */
    private fun trace(ip: String): String = try {
        val c = URL("http://$ip/cdn-cgi/trace").openConnection() as HttpURLConnection
        c.connectTimeout = 2_500; c.readTimeout = 2_500; c.instanceFollowRedirects = false
        val body = c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        Regex("colo=(\\w+)").find(body)?.groupValues?.get(1).orEmpty()
    } catch (_: Exception) { "" }

    /** Ping test for one IP: 4 TCP samples on 443 (average of successful ones) + Cloudflare check. */
    suspend fun test(ip: String): IpResult = withContext(Dispatchers.IO) {
        val samples = (1..4).map { tcp(ip, 443, 3_000) }.filter { it > 0 }
        val colo = trace(ip)
        IpResult(ip, if (samples.isEmpty()) -1 else samples.sum() / samples.size, colo.isNotEmpty(), colo)
    }

    suspend fun scan(samples: Int = 700, onProgress: (Int, Int, Int) -> Unit = { _, _, _ -> }): List<IpResult> =
        withContext(Dispatchers.IO) {
            val ips = generateSequence { randomIp() }.distinct().take(samples).toList()
            val sem = Semaphore(64)
            var done = 0; var good = 0
            val res = coroutineScope {
                ips.map { ip ->
                    async {
                        sem.withPermit {
                            ensureActive()
                            val ms = tcp(ip, 443, 2_500)
                            val r = if (ms > 0) IpResult(ip, ms, false) else null
                            synchronized(this@CleanIp) { done++; if (r != null) good++; onProgress(done, ips.size, good) }
                            r
                        }
                    }
                }.awaitAll()
            }.filterNotNull().sortedBy { it.pingMs }.take(12)
            // verify the best ones really behave like Cloudflare, then rank verified first
            coroutineScope {
                res.map { r -> async { IpResult(r.ip, r.pingMs, trace(r.ip).isNotEmpty()) } }.awaitAll()
            }.sortedWith(compareByDescending<IpResult> { it.verified }.thenBy { it.pingMs })
        }
}
