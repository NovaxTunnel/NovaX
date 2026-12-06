package app.novax.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.HttpURLConnection
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

internal object FreeConfigBatch {
    val telegramSources = listOf(
        "v2ray_configs_pool", "VmessProtocol", "mypremium98", "ConfigsHub", "DailyV2RY",
        "Free_Nettm", "v2rayngvpn", "FreakConfig", "PrivateVPNs", "V2Ray_Alpha", "proxy_mtm", "AzadNet_Config",
    ).map { "https://t.me/s/$it" }
    val freeSubs = listOf(
        "ترکیبی ایران (Telegram Collector)" to "https://raw.githubusercontent.com/yebekhe/TelegramV2rayCollector/main/sub/normal/mix",
        "ایران • میلاد طحانیان" to "https://raw.githubusercontent.com/miladtahanian/Config-Collector/main/mixed_iran.txt",
        "ایران • IranianConfigCollectors" to "https://raw.githubusercontent.com/IranianConfigCollectors/ConfigCollectors/main/configs/all.txt",
        "جهانی • MatinGhanbari" to "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/super-sub.txt",
        "جهانی • mahdibland" to "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/sub/sub_merge.txt",
        "جهانی • ALIILAPRO" to "https://raw.githubusercontent.com/ALIILAPRO/v2rayNG-Config/main/sub.txt",
        "جهانی • barry-far" to "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/All_Configs_Sub.txt",
        "تأییدشده • 0xRadikal" to "https://raw.githubusercontent.com/0xRadikal/Free-v2ray-Configs/main/verified/configs.txt",
    )
    private val tgLink = Regex("(?:vless|vmess|trojan|ss)://[^\\s<>\"']+")
    val listSources: List<String> get() = sources

    /**
     * Built-in channels + channels from free-sources.json on GitHub (URL embedded by CI in remote.txt)
     * + channels the user lists one per line in ~/.novax/channels.txt. No app update is needed.
     */
    /** free-sources.json from the repo (same file the Android app reads); empty map when offline. */
    private fun remoteJson(): Map<*, *> = runCatching {
        val base = javaClass.getResourceAsStream("/remote.txt")?.readBytes()?.toString(Charsets.UTF_8)?.trim().orEmpty()
        if (!base.startsWith("http")) return@runCatching emptyMap<Any, Any>()
        val c = java.net.URL(base).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 8_000; c.readTimeout = 10_000
        org.yaml.snakeyaml.Yaml().load<Any>(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }) as? Map<*, *> ?: emptyMap<Any, Any>()
    }.getOrDefault(emptyMap<Any, Any>())

    /** Built-in list sources + "sources" from free-sources.json. */
    fun listSourcesNow(): List<String> =
        (sources + ((remoteJson()["sources"] as? List<*>).orEmpty().map { it.toString() }.filter { it.startsWith("http") })).distinct()

    /** Built-in subscriptions + "subscriptions" ([{name,url}]) from free-sources.json. */
    fun subsNow(): List<Pair<String, String>> {
        val extra = (remoteJson()["subscriptions"] as? List<*>).orEmpty().mapNotNull { o ->
            val m = o as? Map<*, *> ?: return@mapNotNull null
            val url = m["url"]?.toString()?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            (m["name"]?.toString() ?: url) to url
        }
        return (freeSubs + extra).distinctBy { it.second }
    }

    /** Default WARP endpoints + "warp_endpoints" from free-sources.json. */
    fun warpEndpointsNow(): List<String> =
        (listOf("162.159.192.1:2408", "162.159.195.1:2408", "188.114.97.1:2408", "162.159.192.1:500", "188.114.97.1:4500") +
            (remoteJson()["warp_endpoints"] as? List<*>).orEmpty().map { it.toString() }).distinct()

    @Volatile var tgProxy: String = ""

    fun telegramNow(): List<String> {
        tgProxy = (remoteJson()["telegram_proxy"]?.toString().orEmpty()).ifBlank { runCatching { File(System.getProperty("user.home"), ".novax/telegram-proxy.txt").readText().trim() }.getOrDefault("") }
        val names = mutableListOf<String>()
        var wantsAll = false
        runCatching {
            val base = javaClass.getResourceAsStream("/remote.txt")?.readBytes()?.toString(Charsets.UTF_8)?.trim().orEmpty()
            if (base.startsWith("http")) {
                val c = java.net.URL(base.replace("free-sources.json", "telegram-channels.txt")).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 8_000; c.readTimeout = 10_000
                c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }.lineSequence()
                    .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
                    .forEach { if (it.lowercase().replace(Regex("[\\s_-]+"), "") == "alltest") wantsAll = true else names += it }
            }
        }
        // Empty file (or no network) -> built-in default channels.
        if (names.isEmpty() || wantsAll) names += telegramSources.map { it.substringAfterLast('/') }
        runCatching {
            File(System.getProperty("user.home"), ".novax/channels.txt").takeIf { it.isFile }?.readLines()?.forEach { names += it }
        }
        return names.map { it.trim().removePrefix("@").removePrefix("https://t.me/s/").removePrefix("https://t.me/").removePrefix("t.me/").substringBefore('/') }
            .filter { Regex("[A-Za-z][A-Za-z0-9_]{3,31}").matches(it) }.distinct().map { "https://t.me/s/$it" }
    }
    private val sources = listOf(
        "https://raw.githubusercontent.com/yebekhe/TelegramV2rayCollector/main/sub/normal/mix",
        "https://raw.githubusercontent.com/yebekhe/TelegramV2rayCollector/main/sub/base64/mix",
        "https://raw.githubusercontent.com/IranianConfigCollectors/ConfigCollectors/main/configs/all.txt",
        "https://raw.githubusercontent.com/MahsaNetConfigTopic/config/main/xray_final.txt",
        "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/all_sub.txt",
        "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/All_Configs_Sub.txt",
        "https://raw.githubusercontent.com/Epodonios/v2ray-configs/main/All_Configs_Sub.txt",
        "https://raw.githubusercontent.com/Pawdroid/Free-servers/main/sub"
    )
    private val supported = setOf("vless", "vmess", "trojan", "ss")
    private const val MAX_SOURCE_BYTES = 5_000_000
    private const val MAX_CANDIDATES = 300
    private const val TIMEOUT_MS = 2_500

    private fun download(url: String): String {
        if (!url.startsWith("https://t.me/s/")) return downloadOnce(url)
        val path = url.removePrefix("https://t.me/")
        val proxy = tgProxy.trim().trimEnd('/')
        if (proxy.startsWith("http")) runCatching {
            val b = downloadOnce(proxy + "/?c=" + path.removePrefix("s/"))
            if (b.contains("tgme_widget")) return b
        }
        var last: Exception? = null
        for (h in listOf("t.me", "telegram.me", "telegram.dog", "tx.me")) {
            try { val b = downloadOnce("https://$h/$path"); if (b.contains("tgme_widget")) return b } catch (e: Exception) { last = e }
        }
        throw last ?: java.io.IOException("empty telegram page")
    }

    private fun downloadOnce(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 2_500
        connection.readTimeout = 2_500
        connection.setRequestProperty("User-Agent", "NovaX/1.0")
        connection.instanceFollowRedirects = true
        return connection.inputStream.use { input ->
            val output = StringBuilder()
            val buffer = ByteArray(16_384)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_SOURCE_BYTES) { "Source is too large" }
                output.append(String(buffer, 0, count, Charsets.UTF_8))
            }
            output.toString()
        }
    }

    private fun decodeSubscription(body: String): String {
        val value = body.trim().removePrefix("\uFEFF")
        if (value.contains("://")) return value
        val compact = value.filterNot(Char::isWhitespace)
        return runCatching { String(Base64.getDecoder().decode(compact), Charsets.UTF_8) }
            .recoverCatching { String(Base64.getUrlDecoder().decode(compact), Charsets.UTF_8) }
            .getOrDefault(value)
    }

    private fun endpoint(link: String): Pair<String, Int>? {
        return runCatching {
        val scheme = link.substringBefore("://").lowercase()
        if (scheme !in supported) return null
        if (scheme == "vmess") {
            val payload = link.substringAfter("://").substringBefore('#')
            val decoded = String(Base64.getDecoder().decode(payload), Charsets.UTF_8)
            val map = org.yaml.snakeyaml.Yaml().load<Any>(decoded) as? Map<*, *> ?: return null
            val host = map["add"]?.toString()?.takeIf { it.isNotBlank() } ?: return null
            val port = map["port"]?.toString()?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            return host to port
        }
        val uri = URI(link)
        var host = uri.host
        var port = uri.port
        if ((host.isNullOrBlank() || port !in 1..65535) && scheme == "ss") {
            val authority = link.substringAfter("://").substringBefore('#').substringBefore('?')
            val afterAt = authority.substringAfterLast('@', "")
            val target = afterAt.ifBlank { authority.substringBefore('/') }
            val hostPort = target.substringAfterLast('@')
            host = hostPort.substringBeforeLast(':').removeSurrounding("[", "]")
            port = hostPort.substringAfterLast(':', "").toIntOrNull() ?: -1
        }
        if (host.isNullOrBlank() || port !in 1..65535) null else host to port
        }.getOrNull()
    }

    private fun parse(body: String): List<Pair<String, Pair<String, Int>>> {
        if (body.contains("tgme_widget")) {
            val plain = body.replace("&amp;", "&").replace("&#33;", "!").replace("&#39;", "'")
            return tgLink.findAll(plain).map { it.value }.distinct().toList().mapNotNull { l -> endpoint(l)?.let { l to it } }
        }
        val decoded = decodeSubscription(body)
        val links = decoded.lineSequence().map { it.trim() }
            .filter { it.substringBefore("://").lowercase() in supported && "://" in it }
            .distinct().toList()
        return links.mapNotNull { link -> endpoint(link)?.let { link to it } }
    }

    suspend fun run(
        onProgress: suspend (String) -> Unit,
        onHealthy: suspend (String) -> Unit,
        from: List<String> = sources,
    ) = withContext(Dispatchers.IO) {
        val sources = from
        val sourceDone = AtomicInteger(0)
        onProgress("آماده‌سازی دریافت از ${sources.size} منبع…")
        val lists = coroutineScope {
            sources.mapIndexed { index, source ->
                async {
                    val parsed = runCatching { parse(runInterruptible { download(source) }) }.getOrDefault(emptyList())
                    coroutineContext.ensureActive()
                    val done = sourceDone.incrementAndGet()
                    onProgress("دریافت منابع: $done از ${sources.size} • ${parsed.size} کانفیگ از منبع ${index + 1}")
                    parsed
                }
            }.awaitAll()
        }
        val unique = LinkedHashMap<String, Pair<String, Int>>()
        lists.flatten().forEach { (link, endpoint) -> unique.putIfAbsent(link, endpoint) }
        val candidates = unique.entries.take(MAX_CANDIDATES)
        if (candidates.isEmpty()) {
            onProgress("کانفیگ قابل‌آزمایشی از منابع دریافت نشد.")
            return@withContext
        }
        val completed = AtomicInteger(0)
        val healthy = AtomicInteger(0)
        val total = candidates.size
        val semaphore = Semaphore(24)
        onProgress("تعداد $total کانفیگ پیدا شد؛ آزمایش اتصال TCP شروع شد.")
        coroutineScope {
            candidates.map { (link, endpoint) ->
                async {
                    semaphore.withPermit {
                        val started = System.nanoTime()
                        val latency = runCatching {
                            runInterruptible {
                                Socket().use { it.connect(InetSocketAddress(endpoint.first, endpoint.second), TIMEOUT_MS) }
                                (System.nanoTime() - started) / 1_000_000
                            }
                        }.getOrDefault(-1L)
                        coroutineContext.ensureActive()
                        if (latency in 1..TIMEOUT_MS.toLong()) {
                            healthy.incrementAndGet()
                            onHealthy(link)
                        }
                        val done = completed.incrementAndGet()
                        onProgress("$done از $total بررسی شد • ${healthy.get()} اتصال TCP پاسخ‌گو")
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun saveToLibrary(links: List<String>): Int = withContext(Dispatchers.IO) {
        if (links.isEmpty()) return@withContext 0
        val home = File(System.getProperty("user.home"), ".novax").apply { mkdirs() }
        val file = File(home, "free-configs.txt")
        val existing = if (file.isFile) file.readLines().toMutableSet() else mutableSetOf()
        val fresh = links.distinct().filter { existing.add(it) }
        if (fresh.isNotEmpty()) file.appendText(fresh.joinToString(separator = System.lineSeparator(), postfix = System.lineSeparator()))
        fresh.size
    }

    fun libraryPath(): String = File(System.getProperty("user.home"), ".novax/free-configs.txt").absolutePath
}
