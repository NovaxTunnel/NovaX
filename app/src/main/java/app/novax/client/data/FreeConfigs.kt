package app.novax.client.data

import android.content.Context
import android.util.Base64
import app.novax.client.R
import app.novax.client.core.AppSettings
import app.novax.client.core.ConfigBuilder
import app.novax.client.core.CoreBridge
import app.novax.client.core.LinkParser
import app.novax.client.core.Profile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runInterruptible
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

/**
 * Collects public free configs from community lists and Telegram collectors
 * (Iran-focused and global), tests each candidate once, and streams working results.
 *
 * Cancel anytime via coroutine cancellation. There is no hard maximum of kept configs.
 */
object FreeConfigs {
    const val SUB_URL = "novax://free"
    const val SUB_NAME = "کانفیگ رایگان"

    /** Community lists: Telegram collectors + Iran-oriented + global aggregators. Offline sources are skipped. */
    val SOURCES = listOf(
        // Telegram collectors (Iran-focused)
        "https://raw.githubusercontent.com/yebekhe/TelegramV2rayCollector/main/sub/normal/mix",
        "https://raw.githubusercontent.com/yebekhe/TelegramV2rayCollector/main/sub/base64/mix",
        "https://raw.githubusercontent.com/yebekhe/TelegramV2rayCollector/main/sub/normal/vless",
        "https://raw.githubusercontent.com/yebekhe/TelegramV2rayCollector/main/sub/normal/vmess",
        "https://raw.githubusercontent.com/yebekhe/TelegramV2rayCollector/main/sub/normal/trojan",
        "https://raw.githubusercontent.com/yebekhe/TelegramV2rayCollector/main/sub/normal/ss",
        "https://raw.githubusercontent.com/miladtahanian/Config-Collector/main/mixed_iran.txt",
        "https://raw.githubusercontent.com/R3ZARAHIMI/tg-v2ray-configs-every2h/main/Config_jo.txt",
        "https://raw.githubusercontent.com/R3ZARAHIMI/tg-v2ray-configs-every2h/main/Config_jo_Light.txt",
        "https://raw.githubusercontent.com/Alirewa/V2ray-Configs/main/config.txt",
        "https://raw.githubusercontent.com/Alirewa/V2ray-Configs/main/sub1.txt",
        "https://raw.githubusercontent.com/crackbest/V2ray-Config/main/config.txt",
        "https://raw.githubusercontent.com/youfoundamin/V2rayCollector/main/mixed_iran.txt",
        "https://raw.githubusercontent.com/youfoundamin/V2rayCollector/main/vless_iran.txt",
        "https://raw.githubusercontent.com/mohamadfg-dev/telegram-v2ray-configs-collector/main/category/all.txt",
        // Iranian community lists
        "https://raw.githubusercontent.com/IranianConfigCollectors/ConfigCollectors/main/configs/all.txt",
        "https://raw.githubusercontent.com/IranianConfigCollectors/ConfigCollectors/main/configs/vless.txt",
        "https://raw.githubusercontent.com/IranianConfigCollectors/ConfigCollectors/main/configs/vmess.txt",
        "https://raw.githubusercontent.com/IranianConfigCollectors/ConfigCollectors/main/configs/trojan.txt",
        "https://raw.githubusercontent.com/IranianConfigCollectors/ConfigCollectors/main/configs/shadowsocks.txt",
        "https://raw.githubusercontent.com/MahsaNetConfigTopic/config/main/xray_final.txt",
        "https://raw.githubusercontent.com/lagzian/IranConfigCollector/main/Base64.txt",
        "https://raw.githubusercontent.com/MahanKenway/Freedom-V2Ray/main/sub/mix",
        "https://raw.githubusercontent.com/PlanAslii/vira-v2ray-configs/main/all.txt",
        "https://raw.githubusercontent.com/PlanAslii/vira-v2ray-configs/main/countries/IR.txt",
        // Large global aggregators
        "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/all_sub.txt",
        "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/super-sub.txt",
        "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/All_Configs_Sub.txt",
        "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/Sub1.txt",
        "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/Sub2.txt",
        "https://raw.githubusercontent.com/Epodonios/v2ray-configs/main/All_Configs_Sub.txt",
        "https://raw.githubusercontent.com/ebrasha/free-v2ray-public-list/main/V2Ray-Config-By-EbraSha.txt",
        "https://raw.githubusercontent.com/Danialsamadi/v2go/main/AllConfigsSub.txt",
        "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/sub/sub_merge_base64.txt",
        "https://raw.githubusercontent.com/mahdibland/ShadowsocksAggregator/master/sub/sub_merge_base64.txt",
        "https://raw.githubusercontent.com/Pawdroid/Free-servers/main/sub",
        "https://raw.githubusercontent.com/ermaozi/get_subscribe/main/subscribe/v2ray.txt",
        "https://raw.githubusercontent.com/mfuu/v2ray/master/v2ray",
        "https://raw.githubusercontent.com/peasoft/NoMoreWalls/master/list_raw.txt",
        "https://raw.githubusercontent.com/0xRadikal/Free-v2ray-Configs/main/verified/configs.txt",
        "https://raw.githubusercontent.com/0xRadikal/Free-v2ray-Configs/main/top100.txt",
    )

    /** Public Telegram channels read through the t.me web preview (no Telegram app or login needed). */
    val TELEGRAM_CHANNELS = listOf(
        "v2ray_configs_pool", "VmessProtocol", "mypremium98", "ConfigsHub", "DailyV2RY",
        "Free_Nettm", "v2rayngvpn", "FreakConfig", "PrivateVPNs", "V2Ray_Alpha",
        "Outline_Vpn", "iSegaro", "proxy_mtm", "vpn_ioss", "AzadNet_Config",
    )
    val TELEGRAM_SOURCES: List<String> get() = TELEGRAM_CHANNELS.map { "https://t.me/s/$it" }

    /** One-tap free subscriptions (added to the Subscriptions section and refreshed like any other). */
    val FREE_SUBS = listOf(
        "ترکیبی ایران (Telegram Collector)" to "https://raw.githubusercontent.com/yebekhe/TelegramV2rayCollector/main/sub/normal/mix",
        "ایران • میلاد طحانیان" to "https://raw.githubusercontent.com/miladtahanian/Config-Collector/main/mixed_iran.txt",
        "جهانی • mahdibland" to "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/sub/sub_merge.txt",
        "جهانی • ALIILAPRO" to "https://raw.githubusercontent.com/ALIILAPRO/v2rayNG-Config/main/sub.txt",
        "ترکیبی • soroushmirzaei" to "https://raw.githubusercontent.com/soroushmirzaei/telegram-configs-collector/main/splitted/mixed",
        "جهانی • Pawdroid" to "https://raw.githubusercontent.com/Pawdroid/Free-servers/main/sub",
        "ایران • IranianConfigCollectors" to "https://raw.githubusercontent.com/IranianConfigCollectors/ConfigCollectors/main/configs/all.txt",
        "VLESS ایران • youfoundamin" to "https://raw.githubusercontent.com/youfoundamin/V2rayCollector/main/vless_iran.txt",
        "جهانی • MatinGhanbari" to "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/super-sub.txt",
        "جهانی • barry-far" to "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/All_Configs_Sub.txt",
        "جهانی • Epodonios" to "https://raw.githubusercontent.com/Epodonios/v2ray-configs/main/All_Configs_Sub.txt",
        "تأییدشده • 0xRadikal" to "https://raw.githubusercontent.com/0xRadikal/Free-v2ray-Configs/main/verified/configs.txt",
    )

    private val NATIVE_TYPES = setOf("vless", "vmess", "trojan", "ss")
    private const val MAX_BYTES_PER_SOURCE = 8_000_000
    private const val PER_SOURCE = 250
    private const val MAX_CANDIDATES = 480
    private const val TARGET_WORKING = 80
    private const val TEST_BUDGET_MS = 120_000L
    private const val MAX_LATENCY_MS = 3_500L
    private const val TCP_TIMEOUT_MS = 2_000

    /** t.me is often filtered; try its mirror domains before giving up. */
    private fun download(url: String): String {
        if (!url.startsWith("https://t.me/s/")) return downloadOnce(url)
        val path = url.removePrefix("https://t.me/")
        val proxy = telegramProxy.trim().trimEnd('/')
        if (proxy.startsWith("http")) {
            val name = path.removePrefix("s/")
            runCatching {
                var b = downloadOnce("$proxy/?c=$name")
                if (b.contains("tgme_widget")) {
                    var all = b
                    repeat(3) {
                        val oldest = Regex("data-post=\"[^/\"]+/(\\d+)\"").findAll(b).map { it.groupValues[1].toLong() }.minOrNull() ?: return@repeat
                        b = runCatching { downloadOnce("$proxy/?c=$name&before=$oldest") }.getOrDefault("")
                        all += b
                    }
                    return all
                }
            }
        }
        var last: Exception? = null
        for (h in listOf("t.me", "telegram.me", "telegram.dog", "tx.me")) {
            try {
                var b = downloadOnce("https://$h/$path")
                if (!b.contains("tgme_widget")) continue
                // older posts: ?before=<oldest id>, up to 3 extra pages
                var all = b
                repeat(3) {
                    val oldest = Regex("data-post=\"[^/\"]+/(\\d+)\"").findAll(b).map { it.groupValues[1].toLong() }.minOrNull() ?: return@repeat
                    b = runCatching { downloadOnce("https://$h/$path?before=$oldest") }.getOrDefault("")
                    all += b
                }
                return all
            } catch (e: Exception) { last = e }
        }
        throw last ?: java.io.IOException("empty telegram page")
    }

    @Volatile var telegramProxy: String = ""

    private fun downloadOnce(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.setRequestProperty("User-Agent", "NovaX/1.0")
        c.instanceFollowRedirects = true
        return c.inputStream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16_384)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_BYTES_PER_SOURCE) break
                out.write(buf, 0, n)
            }
            String(out.toByteArray(), Charsets.UTF_8)
        }
    }

    private val LINK_RE = Regex("(?:vless|vmess|trojan|ss)://[^\\s<>\"']+")

    private fun parse(body: String): List<Profile> {
        var text = body.trim().removePrefix("\uFEFF")
        if (text.contains("tgme_widget")) {
            // Telegram web preview: pull links out of the HTML.
            val plain = text.replace(Regex("<br\\s*/?>"), "\n").replace(Regex("<[^>]+>"), "\n")
                .replace("&amp;", "&").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">")
                .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toInt().toChar().toString() }
            return LINK_RE.findAll(plain).mapNotNull { LinkParser.parseLine(it.value) }.toList()
        }
        if (!text.contains("://")) {
            text = runCatching { String(Base64.decode(text, Base64.DEFAULT), Charsets.UTF_8) }.getOrNull()
                ?: runCatching { String(Base64.decode(text, Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8) }.getOrNull()
                ?: return emptyList()
        }
        return text.lineSequence().mapNotNull { LinkParser.parseLine(it) }.toList()
    }

    private fun tcpPing(host: String, port: Int): Long = try {
        val t0 = System.nanoTime()
        Socket().use { it.connect(InetSocketAddress(host, port), TCP_TIMEOUT_MS) }
        (System.nanoTime() - t0) / 1_000_000
    } catch (_: Exception) { -1 }

    /**
     * Fetches candidates from all sources, tests each once, and reports working configs
     * as soon as they pass via [onWorking]. Cancel the calling coroutine to stop early.
     */
    suspend fun fetchAndTest(
        ctx: Context,
        st: AppSettings,
        onProgress: (String) -> Unit,
        onWorking: suspend (Profile, Long) -> Unit = { _, _ -> },
        sources: List<String> = SOURCES,
    ): List<Pair<Profile, Long>> = withContext(Dispatchers.IO) {
        val sourceDone = AtomicInteger(0)
        onProgress("آماده‌سازی دریافت از ${sources.size} منبع…")
        val lists = coroutineScope {
            sources.mapIndexed { index, url ->
                async {
                    ensureActive()
                    val parsed = runCatching { parse(runInterruptible { download(url) }) }.getOrDefault(emptyList())
                    ensureActive()
                    val done = sourceDone.incrementAndGet()
                    onProgress("دریافت منابع: $done از ${sources.size} • ${parsed.size} کانفیگ از منبع ${index + 1}")
                    parsed
                }
            }.awaitAll()
        }
        ensureActive()

        val seen = HashSet<String>()
        val candidates = ArrayList<Profile>()
        for (list in lists) {
            candidates += list.shuffled()
                .filter { it.type in NATIVE_TYPES && it.address.isNotBlank() && it.port in 1..65535 && seen.add(it.link) }
                .take(PER_SOURCE)
        }
        candidates.shuffle()
        val tests = candidates.take(MAX_CANDIDATES)
        if (tests.isEmpty()) return@withContext emptyList()

        val real = runCatching { CoreBridge.init(ctx); CoreBridge.hasRealDelay() }.getOrDefault(false)
        val dir = CoreBridge.assetsDir(ctx)
        val url = st.pingUrl.ifBlank { "https://www.gstatic.com/generate_204" }
        val sem = Semaphore(if (real) 16 else 48)
        val working = ArrayList<Pair<Profile, Long>>()
        val lock = Mutex()
        var tested = 0
        val total = tests.size
        val deadline = System.currentTimeMillis() + TEST_BUDGET_MS

        for (batch in tests.chunked(if (real) 32 else 96)) {
            ensureActive()
            val results = coroutineScope {
                batch.map { p ->
                    async {
                        if (!coroutineContext.isActive) return@async null
                        sem.withPermit {
                            if (!coroutineContext.isActive) return@withPermit null
                            // Prefer a real proxy delay, but do not discard every candidate
                            // when the bundled core exposes the API yet cannot measure it.
                            val measured = if (real) runCatching {
                                CoreBridge.measureDelay(ConfigBuilder.build(p, st, dir, forTest = true), url)
                            }.getOrDefault(-1L) else -1L
                            val ms = measured.takeIf { it in 1..MAX_LATENCY_MS }
                                ?: runInterruptible { tcpPing(p.address, p.port) }
                            coroutineContext.ensureActive()
                            if (ms in 1..MAX_LATENCY_MS) p to ms else null
                        }
                    }
                }.awaitAll()
            }
            ensureActive()
            tested += batch.size
            for (hit in results.filterNotNull()) {
                ensureActive()
                lock.withLock {
                    ensureActive()
                    working += hit
                    onWorking(hit.first, hit.second)
                }
            }
            onProgress(ctx.getString(R.string.free_testing, tested, total, working.size))
            if (working.size >= TARGET_WORKING || System.currentTimeMillis() >= deadline) break
        }
        working.sortedBy { it.second }.take(TARGET_WORKING)
    }
}
