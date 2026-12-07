package app.novax.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.*
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import org.yaml.snakeyaml.Yaml
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import java.util.Base64
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private class DesktopPalette(val name: String, val primary: Color, val secondary: Color, val bg: Color, val surface: Color)
private val PALETTES = listOf(
    DesktopPalette("نوا", Color(0xFF7C5CFF), Color(0xFF22D3EE), Color(0xFF080B14), Color(0xFF111626)),
    DesktopPalette("اقیانوس", Color(0xFF3B82F6), Color(0xFF14B8A6), Color(0xFF061018), Color(0xFF0E1B26)),
    DesktopPalette("غروب", Color(0xFFFB923C), Color(0xFFF43F5E), Color(0xFF140A0A), Color(0xFF211214)),
    DesktopPalette("جنگل", Color(0xFF22C55E), Color(0xFFA3E635), Color(0xFF07110C), Color(0xFF0F1D15)),
    DesktopPalette("صورتی", Color(0xFFEC4899), Color(0xFFA855F7), Color(0xFF120815), Color(0xFF1D1024)),
    DesktopPalette("آمولد", Color(0xFF8B5CF6), Color(0xFF06B6D4), Color(0xFF000000), Color(0xFF0B0B0F)),
)
private val themeFile get() = File(System.getProperty("user.home"), ".novax/theme.txt")
private val glowFile get() = File(System.getProperty("user.home"), ".novax/glow.txt")
private val proxyModeFile get() = File(System.getProperty("user.home"), ".novax/proxy-mode.txt")
private val portFile get() = File(System.getProperty("user.home"), ".novax/port.txt")
private fun loadTheme(): Int = runCatching { themeFile.readText().trim().toInt() }.getOrDefault(0).coerceIn(0, PALETTES.lastIndex)
private fun saveTheme(i: Int) { runCatching { themeFile.parentFile.mkdirs(); themeFile.writeText(i.toString()) } }
private fun loadGlow(): Boolean = runCatching { glowFile.readText().trim() != "0" }.getOrDefault(true)
private fun saveGlow(on: Boolean) { runCatching { glowFile.parentFile.mkdirs(); glowFile.writeText(if (on) "1" else "0") } }

/** Same idea as v2rayN system-proxy modes. */
internal enum class ProxyMode(val label: String) {
    SET("تنظیم پراکسی سیستم"),
    CLEAR("پاک کردن پراکسی سیستم"),
    KEEP("بدون تغییر پراکسی سیستم"),
}
private fun loadProxyMode(): ProxyMode = runCatching {
    when (proxyModeFile.readText().trim().uppercase()) {
        "CLEAR" -> ProxyMode.CLEAR
        "KEEP" -> ProxyMode.KEEP
        else -> ProxyMode.SET
    }
}.getOrDefault(ProxyMode.SET)
private fun saveProxyMode(m: ProxyMode) { runCatching { proxyModeFile.parentFile.mkdirs(); proxyModeFile.writeText(m.name) } }
private fun loadPort(): String = runCatching { portFile.readText().trim() }.getOrNull()?.takeIf { it.toIntOrNull() in 1..65535 } ?: "7890"
private fun savePort(p: String) { runCatching { portFile.parentFile.mkdirs(); portFile.writeText(p) } }

internal enum class Engine(val label: String) {
    XRAY("Xray"), CLASH("Mihomo"), SINGBOX("sing-box"),
    /** WireGuard runs on the Xray core (its built-in WireGuard outbound). */
    WIREGUARD("WireGuard"),
}

private fun localProxyFor(engine: Engine, file: File, fallbackPort: Int): java.net.Proxy? = runCatching {
    fun proxy(type: java.net.Proxy.Type, rawPort: Any?): java.net.Proxy? {
        val p = (rawPort as? Number)?.toInt() ?: rawPort?.toString()?.toIntOrNull() ?: return null
        if (p !in 1..65535) return null
        return java.net.Proxy(type, InetSocketAddress("127.0.0.1", p))
    }
    when (engine) {
        Engine.WIREGUARD -> java.net.Proxy(java.net.Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", fallbackPort))
        Engine.CLASH -> {
            val root = Yaml().load<Any>(mihomoYamlText(file)) as? Map<*, *> ?: emptyMap<Any, Any>()
            proxy(java.net.Proxy.Type.HTTP, root["mixed-port"] ?: root["port"])
                ?: proxy(java.net.Proxy.Type.SOCKS, root["socks-port"])
                ?: java.net.Proxy(java.net.Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", fallbackPort))
        }
        Engine.XRAY -> {
            val root = loadJsonMap(file.readText())
            val inbound = (root["inbounds"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
                .firstOrNull {
                    it["protocol"]?.toString()?.lowercase() in setOf("http", "socks") &&
                        (it["listen"] == null || it["listen"].toString() in setOf("127.0.0.1", "localhost", "::1", "0.0.0.0", "::"))
                }
            if (inbound == null) java.net.Proxy(java.net.Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", fallbackPort)) else {
                val type = if (inbound["protocol"]?.toString()?.equals("socks", true) == true) java.net.Proxy.Type.SOCKS else java.net.Proxy.Type.HTTP
                proxy(type, inbound["port"])
            }
        }
        Engine.SINGBOX -> {
            val root = loadJsonMap(file.readText())
            val inbounds = (root["inbounds"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
            val inbound = inbounds.firstOrNull {
                it["type"]?.toString()?.lowercase() in setOf("mixed", "http", "socks") &&
                    (it["listen"] == null || it["listen"].toString() in setOf("127.0.0.1", "localhost", "::1", "0.0.0.0", "::"))
            }
            if (inbound == null) java.net.Proxy(java.net.Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", fallbackPort))
            else {
                val type = if (inbound["type"]?.toString()?.equals("socks", true) == true) java.net.Proxy.Type.SOCKS else java.net.Proxy.Type.HTTP
                proxy(type, inbound["listen_port"])
            }
        }
    }
}.getOrNull()

/** A path passed on the command line (Windows "Open with" / drag onto the exe) is opened on start. */
fun main(args: Array<String>) {
    // Prepare cores BEFORE the window appears so Connect never waits on extract/AV scan.
    Thread({ runCatching { CoreRunner.prepareCoresAtStartup() } }, "novax-core-warm").apply {
        isDaemon = true
        priority = Thread.NORM_PRIORITY + 1
        start()
    }
    application {
        val state = rememberWindowState(size = DpSize(420.dp, 780.dp))
        Window(
            onCloseRequest = ::exitApplication,
            title = "NovaX",
            state = state,
        ) {
            DesktopUi(args.firstOrNull())
        }
    }
}

@Composable
private fun DesktopUi(initialFile: String?) {
    var engine by remember { mutableStateOf(Engine.CLASH) }
    var config by remember { mutableStateOf<File?>(null) }
    var status by remember { mutableStateOf("یک فایل کانفیگ انتخاب کنید.") }
    var running by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf(false) }
    var tun by remember { mutableStateOf(false) }
    var proxyMode by remember { mutableStateOf(loadProxyMode()) }
    var connectedAt by remember { mutableStateOf(0L) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var rxSpeed by remember { mutableStateOf(0L) }
    var txSpeed by remember { mutableStateOf(0L) }
    var rxTotal by remember { mutableStateOf(0L) }
    var txTotal by remember { mutableStateOf(0L) }
    var selectedNode by remember { mutableStateOf<DesktopNode?>(null) }
    var originalFile by remember { mutableStateOf<File?>(null) }
    var port by remember { mutableStateOf(loadPort()) }
    var pingBusy by remember { mutableStateOf(false) }
    var pingStatus by remember { mutableStateOf("") }
    var publicIp by remember { mutableStateOf("در حال دریافت...") }
    var publicCountry by remember { mutableStateOf("") }
    var publicFlag by remember { mutableStateOf("🌐") }
    var subscriptions by remember { mutableStateOf(DesktopSubscriptionStore.loadSubscriptions()) }
    var selectedSubId by remember { mutableStateOf(DesktopSubscriptionStore.loadSelected(subscriptions)) }
    var subNodes by remember { mutableStateOf(DesktopSubscriptionStore.loadNodes(selectedSubId)) }
    var subBusyId by remember { mutableStateOf<String?>(null) }
    var subDialog by remember { mutableStateOf(false) }
    var subName by remember { mutableStateOf("") }
    var subUrl by remember { mutableStateOf("") }
    var nodePings by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var nodesPingBusy by remember { mutableStateOf(false) }
    var themeIdx by remember { mutableStateOf(loadTheme()) }
    var glowOn by remember { mutableStateOf(loadGlow()) }
    var tab by remember { mutableStateOf(0) }
    var serverSection by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    fun chooseSubscription(id: String) {
        selectedSubId = id
        DesktopSubscriptionStore.saveSelected(id)
        subNodes = DesktopSubscriptionStore.loadNodes(id)
        nodePings = emptyMap()
    }

    fun refreshDesktopSubscription(sub: DesktopSubscription) {
        if (subBusyId != null) return
        scope.launch {
            subBusyId = sub.id
            try {
                val nodes = withContext(Dispatchers.IO) { DesktopSubscriptionStore.refresh(sub) }
                if (selectedSubId == sub.id) subNodes = nodes
                status = "اشتراک «${sub.name}» به‌روزرسانی شد؛ ${nodes.size} کانفیگ دریافت شد."
            } catch (e: Exception) {
                status = "به‌روزرسانی اشتراک ناموفق بود: ${e.message ?: "خطای شبکه"}"
            } finally { subBusyId = null }
        }
    }

    val runner = remember { CoreRunner() }
    LaunchedEffect(Unit) {
        // Never block the UI. Proxy restore + any remaining core prep run in the background.
        scope.launch(Dispatchers.IO) { runCatching { runner.restoreSystemProxy() } }
        scope.launch(Dispatchers.IO) { runCatching { CoreRunner.prepareCoresAtStartup() } }
        Runtime.getRuntime().addShutdownHook(Thread { runCatching { runner.stop() } })
    }

    fun toggleConnection() {
        if (connecting) return
        if (running) {
            connecting = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { runner.stop() }
                    running = false
                    status = "اتصال قطع شد"
                } catch (e: Exception) {
                    status = "قطع اتصال ناموفق بود: ${e.message ?: "خطای نامشخص"}"
                } finally {
                    connecting = false
                }
            }
        } else {
            val selected = config ?: run { status = "ابتدا یک کانفیگ انتخاب کنید"; return }
            val selectedPort = port.toIntOrNull()?.takeIf { it in 1..65535 }
                ?: run { status = "پورت نامعتبر است"; return }
            connecting = true
            status = "در حال اتصال…"
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        runner.start(engine, selected, tun && engine != Engine.WIREGUARD, selectedPort)
                    }
                    // Connected as soon as core is up — proxy never blocks this state.
                    running = true
                    connecting = false
                    status = "متصل شد"
                    if (!(tun && engine != Engine.WIREGUARD)) {
                        scope.launch(Dispatchers.IO) {
                            runCatching {
                                when (proxyMode) {
                                    ProxyMode.SET -> runner.enableSystemProxy(selectedPort)
                                    ProxyMode.CLEAR -> runner.clearSystemProxyOnly()
                                    ProxyMode.KEEP -> {}
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.IO) { runCatching { runner.stop() } }
                    running = false
                    connecting = false
                    status = "اتصال ناموفق بود: ${e.message ?: "خطای نامشخص"}"
                }
            }
        }
    }

    LaunchedEffect(running) {
        if (!running) { rxSpeed = 0; txSpeed = 0; return@LaunchedEffect }
        connectedAt = System.currentTimeMillis(); rxTotal = 0; txTotal = 0
        val base = withContext(Dispatchers.IO) { NetStats.read(tun && engine != Engine.WIREGUARD) }
        var last = base
        while (true) {
            delay(1000)
            nowMs = System.currentTimeMillis()
            val cur = withContext(Dispatchers.IO) { NetStats.read(tun && engine != Engine.WIREGUARD) }
            if (cur != null && last != null && base != null) {
                val d = 1
                rxSpeed = (cur.first - last.first).coerceAtLeast(0) / d; txSpeed = (cur.second - last.second).coerceAtLeast(0) / d
                rxTotal = (cur.first - base.first).coerceAtLeast(0) / d; txTotal = (cur.second - base.second).coerceAtLeast(0) / d
            }
            last = cur
        }
    }

    LaunchedEffect(running, tun, proxyMode, port, engine, config) {
        if (!running) {
            publicIp = "پس از اتصال نمایش داده می‌شود"
            publicCountry = ""
            publicFlag = "🌐"
        } else {
            val fallbackPort = port.toIntOrNull()?.takeIf { it in 1..65535 } ?: 7890
            // Query through the core's own loopback inbound. Do not use NO_PROXY in TUN mode:
            // that would report the machine's direct ISP address instead of the tunnel egress.
            val preferLocal = proxyMode != ProxyMode.KEEP || config != null
            val routeProxy = if (config != null) {
                localProxyFor(engine, config!!, fallbackPort)
                    ?: if (preferLocal) java.net.Proxy(java.net.Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", fallbackPort)) else null
            } else if (preferLocal) {
                java.net.Proxy(java.net.Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", fallbackPort))
            } else null
            if (routeProxy == null) {
                publicIp = "پروکسی محلی هسته برای بررسی IP در دسترس نیست"
                publicCountry = ""
                publicFlag = "🌐"
            } else {
                publicIp = "در حال بررسی IP خروجی…"
                val result = withContext(Dispatchers.IO) {
                    val providers = listOf(
                        Triple("https://ipwho.is/", "country", "country_code"),
                        Triple("https://ipapi.co/json/", "country_name", "country_code"),
                        Triple("https://ipinfo.io/json", "country", "country")
                    )
                    var found: Triple<String, String, String>? = null
                    for ((url, countryField, codeField) in providers) {
                        val attempt = runCatching {
                            val connection = java.net.URL(url).openConnection(routeProxy) as java.net.HttpURLConnection
                            connection.connectTimeout = 5000
                            connection.readTimeout = 5000
                            connection.setRequestProperty("Accept", "application/json")
                            connection.setRequestProperty("User-Agent", "NovaX/1.0")
                            try {
                                if (connection.responseCode !in 200..299) return@runCatching null
                                val body = connection.inputStream.bufferedReader().use { it.readText() }
                                fun field(name: String): String {
                                    val marker = "\"" + name + "\""
                                    val after = body.substringAfter(marker, "")
                                    return after.substringAfter(":", "").trim().removePrefix("\"").substringBefore("\"")
                                }
                                val ip = field("ip")
                                if (ip.isBlank()) return@runCatching null
                                val country = field(countryField)
                                val code = field(codeField).uppercase()
                                Triple(ip, country, code)
                            } finally { connection.disconnect() }
                        }.getOrNull()
                        if (attempt != null) { found = attempt; break }
                    }
                    found
                }
                if (result != null) {
                    publicIp = result.first
                    publicCountry = result.second
                    publicFlag = result.third.map { String(Character.toChars(0x1F1E6 + it.code - 'A'.code)) }.joinToString("").ifBlank { "🌐" }
                } else {
                    publicIp = "IP خروجی از مسیر تونل دریافت نشد"
                    publicCountry = ""
                    publicFlag = "🌐"
                }
            }
        }
    }

    fun openConfig(original: File) {
        try {
            var candidate = original
            // The file decides the engine: .conf -> WireGuard, sing-box JSON vs Xray JSON, .yaml -> Mihomo.
            var target = detectEngine(candidate) ?: engine
            if (tun && target == Engine.XRAY) {
                // Xray has no TUN: convert the Xray outbound to a sing-box config (v2rayN does the same).
                candidate = File(System.getProperty("user.home"), ".novax/subscription-configs/" + original.nameWithoutExtension + "-tun.json")
                    .also { it.parentFile.mkdirs(); it.writeText(SingBoxLink.fromXray(original.readText())) }
                target = Engine.SINGBOX
            }
            originalFile = original
            validate(candidate, target)
            engine = target
            config = candidate
            pingStatus = ""
            status = "فایل معتبر: ${candidate.name} (${target.label})"
        } catch (e: Exception) { status = "خطا: ${e.message}" }
    }
    LaunchedEffect(initialFile) {
        if (initialFile != null && !running) File(initialFile).takeIf { it.isFile }?.let { openConfig(it) }
    }

    suspend fun startCoreNow() {
        val selected = config ?: return
        val selectedPort = port.toIntOrNull()?.takeIf { it in 1..65535 } ?: 7890
        connecting = true
        status = "در حال اتصال…"
        try {
            withContext(Dispatchers.IO) {
                runner.start(engine, selected, tun && engine != Engine.WIREGUARD, selectedPort)
            }
            running = true
            connecting = false
            status = "متصل شد"
            if (!(tun && engine != Engine.WIREGUARD)) {
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        when (proxyMode) {
                            ProxyMode.SET -> runner.enableSystemProxy(selectedPort)
                            ProxyMode.CLEAR -> runner.clearSystemProxyOnly()
                            ProxyMode.KEEP -> {}
                        }
                    }
                }
            }
        } catch (e: Exception) {
            withContext(Dispatchers.IO) { runCatching { runner.stop() } }
            running = false
            connecting = false
            status = "اتصال ناموفق بود: ${e.message ?: "خطای نامشخص"}"
        }
    }

    /** Opens a subscription node. With TUN on, share links become sing-box configs (like v2rayN). Switching while connected reconnects. */
    fun openDesktopNode(node: DesktopNode, goHome: Boolean = true) {
        try {
            val p = port.toIntOrNull()?.takeIf { it in 1..65534 } ?: 7890
            selectedNode = node
            val file = if (tun && node.kind == "share") {
                File(System.getProperty("user.home"), ".novax/subscription-configs/" + node.id + "-tun.json")
                    .also { it.parentFile.mkdirs(); it.writeText(SingBoxLink.build(node.raw)) }
            } else DesktopSubscriptionStore.materialize(node, p)
            if (running) {
                scope.launch {
                    connecting = true
                    withContext(Dispatchers.IO) { runner.stop() }
                    running = false
                    openConfig(file)
                    startCoreNow()
                }
            } else openConfig(file)
            if (goHome) tab = 0
        } catch (e: Exception) { status = "باز کردن کانفیگ ناموفق بود: ${e.message}" }
    }
    suspend fun testDesktopNode(node: DesktopNode): Long = withContext(Dispatchers.IO) {
        if (node.kind == "share") {
            val testPort = java.net.ServerSocket(0).use { it.localPort }
            val testConfig = DesktopSubscriptionStore.materialize(node, testPort)
            runCatching { runner.probeXray(testConfig, testPort) }.getOrDefault(-1L)
        } else {
            DesktopSubscriptionStore.ping(node)
        }
    }

    val pal = PALETTES[themeIdx]
    val textHi = Color(0xFFF1F5FF)
    val textLo = Color(0xFF8B93AD)
    MaterialTheme(colorScheme = darkColorScheme(
        primary = pal.primary, secondary = pal.secondary, background = pal.bg, surface = pal.surface,
        surfaceVariant = pal.surface, onSurface = textHi, onBackground = textHi,
        onPrimary = Color.White, onSurfaceVariant = textLo,
    ), shapes = Shapes(
        extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(14.dp), medium = RoundedCornerShape(20.dp),
        large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(28.dp),
    )) {
      // Same dual radial glow as Android NovaBackground
      Box(
        Modifier
          .fillMaxSize()
          .background(pal.bg)
          .drawBehind {
              if (glowOn) {
                  drawRect(
                      Brush.radialGradient(
                          colors = listOf(pal.primary.copy(alpha = 0.30f), Color.Transparent),
                          center = Offset(size.width * 0.1f, size.height * 0.02f),
                          radius = size.width * 1.0f,
                      )
                  )
                  drawRect(
                      Brush.radialGradient(
                          colors = listOf(pal.secondary.copy(alpha = 0.16f), Color.Transparent),
                          center = Offset(size.width * 0.95f, size.height * 0.55f),
                          radius = size.width * 0.9f,
                      )
                  )
              }
          },
      ) {
        Column(Modifier.fillMaxSize()) {
          Column(
            Modifier.weight(1f).fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .animateContentSize(tween(240)),
            verticalArrangement = Arrangement.spacedBy(14.dp)
          ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(Brush.linearGradient(listOf(pal.primary, pal.secondary))), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Icon(Icons.Rounded.Bolt, null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Text("NovaX", fontSize = 22.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = textHi)
            }
            if (tab == 1) {
                TabRow(selectedTabIndex = serverSection, containerColor = Color.Transparent, contentColor = pal.secondary) {
                    Tab(selected = serverSection == 0, onClick = { serverSection = 0 }, text = { Text("اشتراک‌ها") })
                    Tab(selected = serverSection == 1, onClick = { serverSection = 1 }, text = { Text("کانفیگ‌ها") })
                }
            }
            AnimatedVisibility(
                visible = tab == 0,
                enter = fadeIn(tween(240)) + slideInHorizontally(tween(260)) { it / 18 },
                exit = fadeOut(tween(160)) + slideOutHorizontally(tween(180)) { -it / 24 },
            ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            DesktopConnectButton(running, connecting, pal.primary, pal.secondary, ::toggleConnection)
            Text(
                if (running) "متصل • " + fmtDur(nowMs - connectedAt) else if (connecting) "در حال اتصال…" else status,
                color = if (running) Color(0xFF34D399) else if (connecting) Color(0xFFFBBF24) else Color(0xFF8B93AD),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.fillMaxWidth(),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            if (running) {
                val code = publicFlag.codePoints().toArray().filter { it in 0x1F1E6..0x1F1FF }.map { ('A'.code + it - 0x1F1E6).toChar() }.joinToString("")
                val ok = publicCountry.isNotBlank() || code.isNotBlank()
                GlassBox(accent = if (ok) Color(0xFF34D399) else Color.White) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("IP شما", color = Color(0xFF8B93AD), style = MaterialTheme.typography.labelMedium)
                            Text(publicIp, color = Color(0xFFF1F5FF), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            if (publicCountry.isNotBlank() || code.isNotBlank()) Text(listOf(publicCountry, code).filter { it.isNotBlank() }.joinToString(" • "), color = Color(0xFF8B93AD), style = MaterialTheme.typography.bodySmall)
                        }
                        if (code.length == 2) FlagImage(code, java.net.Proxy(java.net.Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port.toIntOrNull() ?: 7890)), Modifier.size(width = 56.dp, height = 40.dp))
                    }
                }
                GlassBox {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                            Text("↓ دانلود", color = Color(0xFF34D399), style = MaterialTheme.typography.labelMedium)
                            Text(fmtBytes(rxSpeed) + "/s", color = Color(0xFFF1F5FF), style = MaterialTheme.typography.titleMedium)
                            Text("کل: " + fmtBytes(rxTotal), color = Color(0xFF8B93AD), style = MaterialTheme.typography.bodySmall)
                        }
                        Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                            Text("↑ آپلود", color = Color(0xFF22D3EE), style = MaterialTheme.typography.labelMedium)
                            Text(fmtBytes(txSpeed) + "/s", color = Color(0xFFF1F5FF), style = MaterialTheme.typography.titleMedium)
                            Text("کل: " + fmtBytes(txTotal), color = Color(0xFF8B93AD), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            GlassBox(onClick = { tab = 1 }) {
                Text("سرور انتخاب‌شده", color = Color(0xFF8B93AD), style = MaterialTheme.typography.labelMedium)
                Text(selectedNode?.let { it.name } ?: config?.nameWithoutExtension ?: "هیچ سروری انتخاب نشده", color = Color(0xFFF1F5FF), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                if (config != null) Text(
                    engine.label + when {
                        tun && engine != Engine.WIREGUARD -> " • TUN"
                        proxyMode == ProxyMode.SET -> " • پراکسی سیستم"
                        proxyMode == ProxyMode.CLEAR -> " • بدون پراکسی سیستم"
                        else -> " • پراکسی دستی"
                    },
                    color = Color(0xFF8B93AD),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            }
            }
            AnimatedVisibility(
                visible = tab == 1 && serverSection == 0,
                enter = fadeIn(tween(240)) + slideInHorizontally(tween(260)) { it / 18 },
                exit = fadeOut(tween(160)) + slideOutHorizontally(tween(180)) { -it / 24 },
            ) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("اشتراک‌ها", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    Button(onClick = { subName = ""; subUrl = ""; subDialog = true }) { Text("+ افزودن اشتراک") }
                }
                subscriptions.forEachIndexed { index, sub ->
                    Card(Modifier.fillMaxWidth().clickable { chooseSubscription(sub.id); serverSection = 1; tab = 1 }) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(sub.name, style = MaterialTheme.typography.titleMedium)
                                Text("${DesktopSubscriptionStore.loadNodes(sub.id).size} کانفیگ", style = MaterialTheme.typography.bodySmall)
                            }
                            if (subBusyId == sub.id) CircularProgressIndicator(Modifier.size(20.dp))
                            else IconButton(onClick = { refreshDesktopSubscription(sub) }) { Text("↻") }
                            IconButton(enabled = index > 0, onClick = { subscriptions = DesktopSubscriptionStore.moveSubscription(subscriptions, sub.id, -1) }) { Text("↑") }
                            IconButton(enabled = index < subscriptions.lastIndex, onClick = { subscriptions = DesktopSubscriptionStore.moveSubscription(subscriptions, sub.id, 1) }) { Text("↓") }
                            IconButton(onClick = {
                                subscriptions = DesktopSubscriptionStore.deleteSubscription(subscriptions, sub.id)
                                if (selectedSubId == sub.id) chooseSubscription(subscriptions.firstOrNull()?.id ?: "")
                            }) { Text("×") }
                        }
                    }
                }
                if (subscriptions.isEmpty()) Text("هنوز اشتراکی اضافه نشده است. برای افزودن، دکمهٔ + را بزنید.", style = MaterialTheme.typography.bodyMedium)
                if (subDialog) {
                    AlertDialog(
                        onDismissRequest = { subDialog = false },
                        title = { Text("افزودن اشتراک") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(subName, { subName = it }, label = { Text("نام اشتراک") }, singleLine = true)
                                OutlinedTextField(subUrl, { subUrl = it }, label = { Text("لینک اشتراک") }, singleLine = true)
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                if (subUrl.startsWith("http")) {
                                    val added = DesktopSubscriptionStore.addSubscription(subscriptions, subName, subUrl.trim())
                                    subscriptions = added.first
                                    chooseSubscription(added.second.id)
                                    serverSection = 1
                                    subDialog = false
                                    refreshDesktopSubscription(added.second)
                                }
                            }) { Text("ذخیره") }
                        },
                        dismissButton = { TextButton(onClick = { subDialog = false }) { Text("انصراف") } },
                    )
                }
            }
            AnimatedVisibility(
                visible = tab == 1 && serverSection == 1,
                enter = fadeIn(tween(240)) + slideInHorizontally(tween(260)) { it / 18 },
                exit = fadeOut(tween(160)) + slideOutHorizontally(tween(180)) { -it / 24 },
            ) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("کانفیگ‌ها", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    Button(enabled = !running, onClick = {
                        val dialog = FileDialog(null as Frame?, "انتخاب کانفیگ", FileDialog.LOAD)
                        dialog.isVisible = true
                        if (dialog.file != null) { selectedNode = null; openConfig(File(dialog.directory, dialog.file)) }
                    }) { Text("وارد کردن فایل") }
                    val activeSub = subscriptions.firstOrNull { it.id == selectedSubId }
                    if (activeSub != null) {
                        OutlinedButton(onClick = { refreshDesktopSubscription(activeSub) }, enabled = subBusyId == null) { Text(if (subBusyId == activeSub.id) "در حال دریافت…" else "به‌روزرسانی") }
                    }
                    OutlinedButton(onClick = {
                        if (!nodesPingBusy && subNodes.isNotEmpty()) {
                            nodesPingBusy = true
                            scope.launch {
                                nodePings = withContext(Dispatchers.IO) {
                                    coroutineScope {
                                        val permits = kotlinx.coroutines.sync.Semaphore(4)
                                        subNodes.map { node ->
                                            async {
                                                permits.withPermit { node.id to testDesktopNode(node) }
                                            }
                                        }.awaitAll().toMap()
                                    }
                                }
                                nodesPingBusy = false
                            }
                        }
                    }, enabled = !nodesPingBusy && subNodes.isNotEmpty()) { Text(if (nodesPingBusy) "در حال تست…" else "تست همه") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("اشتراک:")
                    var pickSub by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton(onClick = { pickSub = true }) { Text(subscriptions.firstOrNull { it.id == selectedSubId }?.name ?: "انتخاب اشتراک") }
                        DropdownMenu(expanded = pickSub, onDismissRequest = { pickSub = false }) {
                            subscriptions.forEach { sub -> DropdownMenuItem(text = { Text(sub.name) }, onClick = { chooseSubscription(sub.id); pickSub = false }) }
                        }
                    }
                }
                if (subNodes.isEmpty()) Text("برای این اشتراک هنوز کانفیگی ذخیره نشده است. از بخش اشتراک‌ها آن را به‌روزرسانی کنید.")
                subNodes.forEach { node ->
                    Card(Modifier.fillMaxWidth().clickable { openDesktopNode(node) }) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(node.name, style = MaterialTheme.typography.titleSmall)
                                Text(node.host + ":" + node.port, style = MaterialTheme.typography.bodySmall)
                            }
                            Text(nodePings[node.id]?.let { if (it > 0) "${it} ms" else "قطع" } ?: "—", style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(onClick = {
                                scope.launch {
                                    val value = testDesktopNode(node)
                                    nodePings = nodePings + (node.id to value)
                                }
                            }) { Text("پینگ") }
                            Button(onClick = { openDesktopNode(node) }) { Text("انتخاب") }
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = tab == 2,
                enter = fadeIn(tween(240)) + slideInHorizontally(tween(260)) { it / 18 },
                exit = fadeOut(tween(160)) + slideOutHorizontally(tween(180)) { -it / 24 },
            ) {
                var subsList by remember { mutableStateOf(FreeConfigBatch.freeSubs) }
                LaunchedEffect(Unit) {
                    subsList = withContext(Dispatchers.IO) { FreeConfigBatch.subsNow() }
                }
                var freeBusy by remember { mutableStateOf(false) }
                var freeKeepOnCancel by remember { mutableStateOf(false) }
                var freeCanceling by remember { mutableStateOf(false) }
                var freeProgress by remember { mutableStateOf("") }
                val freeStaged = remember { mutableStateListOf<String>() }
                var freeJob by remember { mutableStateOf<Job?>(null) }

                Text("۱) اسکن کانفیگ‌های رایگان", style = MaterialTheme.typography.titleMedium)
                Text("از فهرست منابع عمومی کانفیگ می‌گیرد، موارد تکراری را حذف می‌کند و هر مورد را با اجرای واقعی هسته و درخواست HTTPS آزمایش می‌کند.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !freeBusy, onClick = {
                        freeStaged.clear()
                        freeProgress = "آماده‌سازی دریافت…"
                        freeKeepOnCancel = false
                        freeCanceling = false
                        freeBusy = true
                        freeJob = scope.launch {
                            try {
                                FreeConfigBatch.run(
                                    onProgress = { message -> withContext(Dispatchers.Main) { freeProgress = message } },
                                    onHealthy = { link -> withContext(Dispatchers.Main) { if (!freeStaged.contains(link)) freeStaged.add(link) } },
                                    from = withContext(Dispatchers.IO) { FreeConfigBatch.listSourcesNow() },
                                )
                                val saved = FreeConfigBatch.saveToLibrary(freeStaged.toList())
                                freeProgress = "پایان آزمایش؛ " + saved + " کانفیگ جدید ذخیره شد."
                                status = "فهرست کانفیگ‌های رایگان: " + FreeConfigBatch.libraryPath()
                                freeStaged.clear()
                            } catch (cancelled: CancellationException) {
                                val keep = freeKeepOnCancel
                                val saved = if (keep) withContext(NonCancellable) { FreeConfigBatch.saveToLibrary(freeStaged.toList()) } else 0
                                if (!keep) freeStaged.clear()
                                freeProgress = if (keep) "متوقف شد؛ " + saved + " کانفیگ پاسخ‌گو ذخیره شد." else "اسکن لغو شد؛ نتایج موقت حذف شدند."
                                if (keep && saved > 0) status = "فهرست کانفیگ‌های رایگان: " + FreeConfigBatch.libraryPath()
                            } catch (e: Exception) {
                                freeProgress = "خطا در اسکن: " + (e.message ?: "خطای نامشخص")
                                freeStaged.clear()
                            } finally {
                                freeBusy = false
                                freeJob = null
                                freeKeepOnCancel = false
                                freeCanceling = false
                            }
                        }
                    }) { Text(if (freeBusy) "در حال اسکن…" else "شروع اسکن و آزمایش") }
                    OutlinedButton(
                        enabled = freeBusy && !freeCanceling,
                        onClick = { freeCanceling = true; freeKeepOnCancel = false; freeProgress = "در حال لغو…"; freeJob?.cancel() }
                    ) { Text("لغو و حذف") }
                    Button(
                        enabled = freeBusy && !freeCanceling,
                        onClick = { freeCanceling = true; freeKeepOnCancel = true; freeProgress = "در حال ذخیره موارد پاسخ‌گو…"; freeJob?.cancel() }
                    ) { Text("توقف و ذخیره (" + freeStaged.size + ")") }
                }
                if (freeProgress.isNotBlank() || freeBusy) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(freeProgress, style = MaterialTheme.typography.bodyMedium)
                            if (freeBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text("کانفیگ‌های پاسخ‌گو در این نوبت: " + freeStaged.size, style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }

                Text("۲) اشتراک‌های رایگان آماده", style = MaterialTheme.typography.titleMedium)
                Text("با افزودن، اشتراک وارد فهرست اشتراک‌ها می‌شود و همان لحظه دریافت می‌شود. به‌روزرسانی بعدی هم کانفیگ‌های قبلی و انتخاب فعلی را حفظ می‌کند.", style = MaterialTheme.typography.bodySmall)
                subsList.forEach { (name, url) ->
                    val existing = subscriptions.firstOrNull { it.url == url }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Button(enabled = subBusyId == null, onClick = {
                            val (next, sub) = DesktopSubscriptionStore.addSubscription(subscriptions, name, url)
                            subscriptions = next
                            chooseSubscription(sub.id)
                            serverSection = 1
                            tab = 1
                            refreshDesktopSubscription(sub)
                        }) { Text(if (existing == null) "افزودن و دریافت" else "به‌روزرسانی") }
                    }
                }
            }
            if (tab == 3) {
            Text("تنظیمات اتصال", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Button(enabled = config != null && !running && !pingBusy, onClick = {
                    val selected = config ?: return@Button
                    if (engine == Engine.WIREGUARD) {
                        pingStatus = "WireGuard از UDP استفاده می‌کند؛ تست TCP برایش معنی ندارد."
                        return@Button
                    }
                    pingBusy = true
                    pingStatus = "در حال انجام یک تست TCP..."
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                val endpoint = extractEndpoint(selected, engine)
                                val started = System.nanoTime()
                                Socket().use { it.connect(InetSocketAddress(endpoint.first, endpoint.second), 1200) }
                                ((System.nanoTime() - started) / 1_000_000.0).toLong()
                            }
                        }
                        pingStatus = result.fold(
                            onSuccess = { "پینگ TCP: $it ms" },
                            onFailure = { "تست ناموفق: ${it.message ?: "اتصال برقرار نشد"}" }
                        )
                        pingBusy = false
                    }
                }) { Text(if (pingBusy) "در حال تست..." else "تست پینگ") }
                if (pingStatus.isNotBlank()) Text(pingStatus)
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("پورت پراکسی محلی")
                Spacer(Modifier.width(10.dp))
                OutlinedTextField(
                    port,
                    {
                        port = it.filter(Char::isDigit).take(5)
                        if (port.toIntOrNull() in 1..65535) savePort(port)
                    },
                    modifier = Modifier.width(110.dp),
                    singleLine = true,
                    enabled = !running,
                )
            }
            Text("پراکسی سیستم (مثل v2rayN)", style = MaterialTheme.typography.titleMedium)
            Text("SET = مثل Set system proxy در v2rayN · CLEAR = خاموش کردن پراکسی · KEEP = دست نزن", color = Color(0xFF8B93AD), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProxyMode.entries.forEach { mode ->
                    val selected = proxyMode == mode
                    FilterChip(
                        selected = selected,
                        onClick = { if (!running) { proxyMode = mode; saveProxyMode(mode) } },
                        enabled = !running,
                        label = { Text(mode.label, fontSize = 12.sp) },
                    )
                }
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = tun, onCheckedChange = { v -> tun = v; (selectedNode?.let { openDesktopNode(it, goHome = false) } ?: originalFile?.let { openConfig(it) }) }, enabled = !connecting)
                Text("حالت TUN (مثل v2rayN) — Administrator لازم است")
            }
            Text(status)
            Text("TUN برای برنامه‌هایی است که پراکسی سیستم را رعایت نمی‌کنند. با Run as administrator اجرا کن. در TUN از Mihomo یا sing-box استفاده می‌شود؛ Xray به‌صورت خودکار به sing-box تبدیل می‌شود.", style = MaterialTheme.typography.bodySmall)
            }
            AnimatedVisibility(
                visible = tab == 3,
                enter = fadeIn(tween(240)) + slideInHorizontally(tween(260)) { it / 18 },
                exit = fadeOut(tween(160)) + slideOutHorizontally(tween(180)) { -it / 24 },
            ) {
                var upd by remember { mutableStateOf<Update.Info?>(null) }
                LaunchedEffect(Unit) { upd = withContext(Dispatchers.IO) { Update.latest() } }
                Text("نسخهٔ فعلی: " + Update.currentVersion, style = MaterialTheme.typography.bodySmall)
                upd?.let { u ->
                    Button(onClick = { runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(u.url)) } }) {
                        Text("نسخهٔ جدید " + u.tag + " آماده است — دانلود")
                    }
                }
                Text("رنگ برنامه", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    PALETTES.forEachIndexed { i, p ->
                        Column(
                            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                            modifier = Modifier.clickable { themeIdx = i; saveTheme(i) },
                        ) {
                            Box(
                                Modifier.size(48.dp).clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(p.primary, p.secondary)))
                                    .border(if (themeIdx == i) 3.dp else 1.dp, if (themeIdx == i) Color.White else Color.Gray, CircleShape)
                            )
                            Text(p.name, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                        glowOn = !glowOn; saveGlow(glowOn)
                    }.padding(vertical = 8.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("افکت نور پس‌زمینه", color = Color(0xFFF1F5FF), fontSize = 15.sp)
                        Text("همان درخشش دوگانهٔ نسخهٔ اندروید", color = Color(0xFF8B93AD), fontSize = 12.sp)
                    }
                    Switch(
                        checked = glowOn,
                        onCheckedChange = { glowOn = it; saveGlow(it) },
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = pal.primary, checkedThumbColor = Color.White,
                            uncheckedTrackColor = Color.White.copy(alpha = 0.10f), uncheckedThumbColor = Color(0xFF8B93AD),
                            uncheckedBorderColor = Color.Transparent,
                        ),
                    )
                }
            }
          }
          DesktopBottomBar(tab, pal.primary) { tab = it }
        }
      }
    }
}

@Composable
private fun DesktopBottomBar(selected: Int, primary: Color, onSelect: (Int) -> Unit) {
    val items = listOf(
        Icons.Rounded.Home to "اصلی",
        Icons.Rounded.Dns to "سرورها",
        Icons.Rounded.CardGiftcard to "رایگان",
        Icons.Rounded.Settings to "تنظیمات",
    )
    val shape = RoundedCornerShape(28.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .clip(shape)
            .background(Color.White.copy(alpha = 0.07f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
            .padding(6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        items.forEachIndexed { index, (icon, label) ->
            val active = selected == index
            val itemColor by animateColorAsState(
                targetValue = if (active) primary else Color.Transparent,
                animationSpec = tween(220),
                label = "nav-item-color",
            )
            Row(
                Modifier
                    .weight(1f)
                    .animateContentSize(tween(220))
                    .clip(RoundedCornerShape(22.dp))
                    .background(itemColor)
                    .clickable { onSelect(index) }
                    .padding(vertical = 11.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Icon(icon, null, tint = if (active) Color.White else Color(0xFF8B93AD), modifier = Modifier.size(22.dp))
                if (active) {
                    Spacer(Modifier.width(6.dp))
                    Text(label, color = Color.White, fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun DesktopConnectButton(running: Boolean, connecting: Boolean, primary: Color, secondary: Color, onClick: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "desktop-connect-pulse")
    val pulse by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart), label = "pulse")
    val tint by animateColorAsState(
        if (running) Color(0xFF34D399) else if (connecting) Color(0xFFFBBF24) else primary,
        label = "connect-tint",
    )
    val grad = when {
        running -> listOf(Color(0xFF34D399), secondary)
        connecting -> listOf(Color(0xFFFBBF24), Color(0xFFFB7185))
        else -> listOf(primary, secondary)
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = androidx.compose.ui.Alignment.Center) {
        Box(Modifier.size(270.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
            if (running || connecting) repeat(3) { index ->
                val phase = (pulse + index / 3f) % 1f
                Box(Modifier.size((170 + 100 * phase).dp).border(2.dp, tint.copy(alpha = (1f - phase) * 0.5f), CircleShape))
            }
            Box(Modifier.size(210.dp).clip(CircleShape).background(Brush.radialGradient(listOf(tint.copy(alpha = 0.35f), Color.Transparent))))
            Box(
                Modifier
                    .size(150.dp)
                    .shadow(28.dp, CircleShape, ambientColor = tint, spotColor = tint)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(grad))
                    .clickable(enabled = !connecting, onClick = onClick),
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) {
                if (connecting) Text("…", color = Color.White, fontSize = 58.sp)
                else Icon(Icons.Rounded.PowerSettingsNew, null, tint = Color.White, modifier = Modifier.size(64.dp))
            }
        }
    }
}

/**
 * Read plain or base64-wrapped Mihomo subscription YAML. Keep the decoded text
 * as the actual profile so the native core receives every protocol and rule.
 */
private fun mihomoYamlText(file: File): String {
    val original = file.readText().removePrefix("\uFEFF").trim()
    fun isMihomoProfile(text: String): Boolean = runCatching {
        val root = Yaml().load<Any>(text) as? Map<*, *> ?: return@runCatching false
        (root["proxies"] as? List<*>)?.isNotEmpty() == true ||
            (root["proxy-providers"] as? Map<*, *>)?.isNotEmpty() == true ||
            (root["proxy-groups"] as? List<*>)?.isNotEmpty() == true ||
            (root["rules"] as? List<*>)?.isNotEmpty() == true ||
            (root["rule-providers"] as? Map<*, *>)?.isNotEmpty() == true
    }.getOrDefault(false)
    if (isMihomoProfile(original)) return original
    val compact = original.filterNot(Char::isWhitespace)
    val decoded = runCatching {
        String(Base64.getMimeDecoder().decode(compact), Charsets.UTF_8).removePrefix("\uFEFF").trim()
    }.getOrNull()
    if (decoded != null && isMihomoProfile(decoded)) return decoded
    error("فایل نه YAML معتبر Mihomo است و نه اشتراک Base64 قابل‌خواندن")
}

/**
 * Returns the first usable upstream endpoint from an imported Mihomo YAML or Xray JSON config.
 * SnakeYAML also accepts JSON documents, so no second parser is required.
 */
private fun extractEndpoint(file: File, engine: Engine): Pair<String, Int> {
    if (engine == Engine.WIREGUARD) return parseWireGuard(file.readText()).let { it.host to it.port }
    if (engine == Engine.SINGBOX) {
        val root = loadJsonMap(file.readText())
        for (o in (root["outbounds"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()) {
            val host = o["server"]?.toString()?.takeIf { it.isNotBlank() } ?: continue
            val port = (o["server_port"] as? Number)?.toInt()?.takeIf { it in 1..65535 } ?: continue
            return host to port
        }
        error("هیچ سرور قابل تستی در کانفیگ پیدا نشد")
    }
    val source = if (engine == Engine.CLASH) mihomoYamlText(file) else file.readText()
    val root = Yaml().load<Any>(source) as? Map<*, *>
        ?: error("ساختار کانفیگ قابل خواندن نیست")
    val candidates: List<*> = when (engine) {
        Engine.CLASH -> root["proxies"] as? List<*> ?: emptyList<Any>()
        else -> root["outbounds"] as? List<*> ?: emptyList<Any>()
    }
    for (candidate in candidates) {
        val item = candidate as? Map<*, *> ?: continue
        val endpoint = if (engine == Engine.CLASH) {
            item["server"]?.toString() to (item["port"] as? Number)?.toInt()
        } else {
            val settings = item["settings"] as? Map<*, *> ?: continue
            val node = (settings["vnext"] as? List<*>)?.firstOrNull() as? Map<*, *>
                ?: (settings["servers"] as? List<*>)?.firstOrNull() as? Map<*, *>
                ?: continue
            (node["address"] ?: node["server"])?.toString() to (node["port"] as? Number)?.toInt()
        }
        val host = endpoint.first?.takeIf { it.isNotBlank() } ?: continue
        val port = endpoint.second?.takeIf { it in 1..65535 } ?: continue
        return host to port
    }
    error("هیچ سرور قابل تستی در کانفیگ پیدا نشد")
}

/** Minimal JSON writer (the desktop module has no JSON library). */
internal fun toJson(v: Any?): String = when (v) {
    null -> "null"
    is Boolean, is Number -> v.toString()
    is Map<*, *> -> v.entries.joinToString(",", "{", "}") { toJson(it.key.toString()) + ":" + toJson(it.value) }
    is Iterable<*> -> v.joinToString(",", "[", "]") { toJson(it) }
    else -> buildString {
        append('"')
        for (c in v.toString()) when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            c == '\r' -> append("\\r")
            c == '\t' -> append("\\t")
            c < ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
        append('"')
    }
}

private fun String.splitList(): List<String> = split(',', ';', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }

private class WgConf(
    val privateKey: String, val addresses: List<String>, val publicKey: String, val psk: String?,
    val endpoint: String, val host: String, val port: Int, val allowedIps: List<String>,
    val mtu: Int?, val keepAlive: Int?, val reserved: List<Int>,
)

/** Standard WireGuard .conf (first [Peer] only). */
private fun parseWireGuard(text: String): WgConf {
    require(text.contains("[Interface]", true) && text.contains("[Peer]", true)) { "فایل WireGuard نیست ([Interface] و [Peer] لازم است)" }
    var section = ""
    val iface = HashMap<String, String>()
    val peers = ArrayList<HashMap<String, String>>()
    for (raw in text.removePrefix("\uFEFF").lines()) {
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
        if (line.startsWith("[")) {
            section = line.trim('[', ']').trim().lowercase()
            if (section == "peer") peers.add(HashMap())
            continue
        }
        val eq = line.indexOf('=')
        if (eq <= 0) continue
        val key = line.substring(0, eq).trim().lowercase()
        val value = line.substring(eq + 1).trim()
        when (section) { "interface" -> iface[key] = value; "peer" -> peers.lastOrNull()?.put(key, value) }
    }
    val peer = peers.firstOrNull() ?: error("بخش [Peer] پیدا نشد")
    val priv = iface["privatekey"].orEmpty().also { require(it.isNotBlank()) { "PrivateKey پیدا نشد" } }
    val pub = peer["publickey"].orEmpty().also { require(it.isNotBlank()) { "PublicKey پیدا نشد" } }
    val endpoint = peer["endpoint"].orEmpty().also { require(it.isNotBlank()) { "Endpoint پیدا نشد" } }
    val host: String
    val port: Int
    if (endpoint.startsWith("[")) {
        host = endpoint.substringAfter('[').substringBefore(']')
        port = endpoint.substringAfter("]:", "").toIntOrNull() ?: error("پورت Endpoint نامعتبر است")
    } else {
        host = endpoint.substringBeforeLast(':')
        port = endpoint.substringAfterLast(':', "").toIntOrNull() ?: error("پورت Endpoint نامعتبر است")
    }
    require(host.isNotBlank() && port in 1..65535) { "Endpoint نامعتبر است" }
    return WgConf(
        privateKey = priv,
        addresses = iface["address"].orEmpty().splitList(),
        publicKey = pub,
        psk = peer["presharedkey"]?.takeIf { it.isNotBlank() },
        endpoint = endpoint, host = host, port = port,
        allowedIps = peer["allowedips"].orEmpty().splitList(),
        mtu = iface["mtu"]?.trim()?.toIntOrNull(),
        keepAlive = peer["persistentkeepalive"]?.trim()?.toIntOrNull()?.takeIf { it > 0 },
        reserved = (iface["reserved"] ?: peer["reserved"]).orEmpty().splitList().mapNotNull { it.toIntOrNull() },
    )
}

/** Xray config that exposes a local HTTP proxy on [port] and SOCKS on port+1, routed through WireGuard. */
private fun wireGuardXrayConfig(text: String, port: Int): String {
    val wg = parseWireGuard(text)
    val peer = linkedMapOf<String, Any?>(
        "publicKey" to wg.publicKey, "endpoint" to wg.endpoint,
        "allowedIPs" to wg.allowedIps.ifEmpty { listOf("0.0.0.0/0", "::/0") },
    )
    wg.psk?.let { peer["preSharedKey"] = it }
    wg.keepAlive?.let { peer["keepAlive"] = it }
    val settings = linkedMapOf<String, Any?>(
        "secretKey" to wg.privateKey, "address" to wg.addresses, "peers" to listOf(peer),
        "mtu" to (wg.mtu ?: 1280), "domainStrategy" to "ForceIP",
    )
    if (wg.reserved.size == 3) settings["reserved"] = wg.reserved
    val inbounds = mutableListOf<Any?>(
        linkedMapOf("tag" to "http-in", "listen" to "127.0.0.1", "port" to port, "protocol" to "http", "settings" to linkedMapOf<String, Any?>()),
    )
    if (port < 65535) inbounds += linkedMapOf(
        "tag" to "socks-in", "listen" to "127.0.0.1", "port" to port + 1, "protocol" to "socks",
        "settings" to linkedMapOf<String, Any?>("udp" to true),
    )
    return toJson(linkedMapOf(
        "log" to linkedMapOf("loglevel" to "warning"),
        "inbounds" to inbounds,
        "outbounds" to listOf(
            linkedMapOf("tag" to "proxy", "protocol" to "wireguard", "settings" to settings),
            linkedMapOf("tag" to "direct", "protocol" to "freedom", "settings" to linkedMapOf<String, Any?>()),
        ),
    ))
}

private fun loadJsonMap(text: String): Map<String, Any?> {
    val root = Yaml().load<Any>(text.removePrefix("\uFEFF")) as? Map<*, *> ?: error("JSON معتبر نیست")
    return root.entries.associate { it.key.toString() to it.value }
}

/** sing-box outbounds are typed with "type"; Xray's use "protocol". */
private fun isSingBoxJson(root: Map<String, Any?>): Boolean {
    val outs = (root["outbounds"] as? List<*>)?.filterIsInstance<Map<*, *>>()
    if (outs == null) return root["endpoints"] is List<*>
    if (outs.any { it.containsKey("protocol") }) return false
    return outs.any { it.containsKey("type") }
}

/** Picks the engine a file belongs to, or null when it is not recognisable. */
private fun detectEngine(file: File): Engine? = runCatching {
    when (file.extension.lowercase()) {
        "yaml", "yml" -> Engine.CLASH
        "conf" -> if (file.readText().contains("[Interface]", true)) Engine.WIREGUARD else null
        "json" -> if (isSingBoxJson(loadJsonMap(file.readText()))) Engine.SINGBOX else Engine.XRAY
        else -> null
    }
}.getOrNull()

/** Add a private loopback HTTP inbound for IP lookup when an Xray profile has no local proxy. */
private fun xrayConfigText(file: File, port: Int): String {
    val root = LinkedHashMap(loadJsonMap(file.readText()))
    val inbounds = (root["inbounds"] as? List<*>)?.filterIsInstance<Map<*, *>>()
        .orEmpty().map { it.entries.associate { e -> e.key.toString() to e.value } }.toMutableList()
    val hasLocalProxy = inbounds.any { inbound ->
        inbound["protocol"]?.toString()?.lowercase() in setOf("http", "socks") &&
            (inbound["listen"] == null || inbound["listen"].toString() in setOf("127.0.0.1", "localhost", "::1", "0.0.0.0", "::"))
    }
    if (!hasLocalProxy) {
        val tag = "novax-ip-in"
        inbounds += linkedMapOf(
            "tag" to tag, "listen" to "127.0.0.1", "port" to port,
            "protocol" to "http", "settings" to linkedMapOf<String, Any?>(),
        )
        val outs = (root["outbounds"] as? List<*>)?.filterIsInstance<Map<*, *>>().orEmpty()
        val preferred = outs.firstOrNull {
            it["tag"]?.toString()?.lowercase() !in setOf("direct", "block")
        } ?: outs.firstOrNull()
        if (preferred != null) {
            val outbounds = outs.map { it.entries.associate { e -> e.key.toString() to e.value }.toMutableMap() }.toMutableList()
            var targetTag = preferred["tag"]?.toString()
            if (targetTag.isNullOrBlank()) {
                targetTag = "novax-default-proxy"
                val index = outs.indexOf(preferred)
                outbounds[index]["tag"] = targetTag
                root["outbounds"] = outbounds
            }
            val routing = ((root["routing"] as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value }
                ?: emptyMap()).toMutableMap()
            val rules = (routing["rules"] as? List<*>)?.toMutableList() ?: mutableListOf()
            rules.add(0, linkedMapOf("type" to "field", "inboundTag" to listOf(tag), "outboundTag" to targetTag))
            routing["rules"] = rules
            root["routing"] = routing
        }
    }
    root["inbounds"] = inbounds
    return toJson(root)
}

/** sing-box config: keep the user's file, add a local mixed inbound (and a TUN inbound when asked). */
private fun singBoxConfigText(file: File, tun: Boolean, port: Int): String {
    val root = LinkedHashMap(loadJsonMap(file.readText()))
    val existing = (root["inbounds"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
        .map { m -> m.entries.associate { it.key.toString() to it.value } }
    val kept = if (tun) existing.filter { it["type"] != "tun" } else existing
    val added = mutableListOf<Map<String, Any?>>()
    if (tun) added += linkedMapOf(
        "type" to "tun", "tag" to "novax-tun", "interface_name" to "NovaX-TUN", "address" to listOf("172.19.0.1/30"),
        "auto_route" to true, "strict_route" to true, "stack" to "mixed",
    )
    val localProxy = kept.firstOrNull { inbound ->
        inbound["type"]?.toString()?.lowercase() in setOf("mixed", "http", "socks") &&
            (inbound["listen"] == null || inbound["listen"].toString() in setOf("127.0.0.1", "localhost", "::1", "0.0.0.0", "::"))
    }
    val ipInboundTag = if (localProxy != null) {
        localProxy["tag"]?.toString()?.takeIf { it.isNotBlank() }
    } else {
        added += linkedMapOf(
            "type" to "mixed", "tag" to "novax-ip-in", "listen" to "127.0.0.1", "listen_port" to port,
        )
        "novax-ip-in"
    }
    root["inbounds"] = kept + added
    if (ipInboundTag != null) {
        val outbounds = (root["outbounds"] as? List<*>)?.filterIsInstance<Map<*, *>>().orEmpty()
        val preferred = (root["route"] as? Map<*, *>)?.get("final")?.toString()?.takeIf { it.isNotBlank() }
            ?: outbounds.firstOrNull { it["tag"]?.toString()?.lowercase() !in setOf("direct", "block") }?.get("tag")?.toString()
        if (!preferred.isNullOrBlank()) {
            val route = ((root["route"] as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value }
                ?: emptyMap()).toMutableMap()
            val rules = (route["rules"] as? List<*>)?.toMutableList() ?: mutableListOf()
            rules.add(0, linkedMapOf("inbound" to listOf(ipInboundTag), "outbound" to preferred))
            route["rules"] = rules
            root["route"] = route
        }
    }
    if (tun) {
        val route = ((root["route"] as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value } ?: emptyMap()).toMutableMap()
        route.putIfAbsent("auto_detect_interface", true)
        root["route"] = route
    }
    return toJson(root)
}

private fun validate(file: File, engine: Engine) {
    require(file.isFile) { "فایل پیدا نشد" }
    when (engine) {
        Engine.SINGBOX -> {
            require(file.extension.lowercase() == "json") { "برای sing-box فایل JSON انتخاب کنید" }
            require(isSingBoxJson(loadJsonMap(file.readText()))) { "این JSON قالب sing-box نیست (outbound ها باید فیلد type داشته باشند)" }
        }
        Engine.WIREGUARD -> {
            require(file.extension.lowercase() in setOf("conf", "txt")) { "برای WireGuard فایل .conf انتخاب کنید" }
            parseWireGuard(file.readText())
        }
        Engine.CLASH -> {
            require(file.extension.lowercase() in setOf("yaml", "yml")) { "برای Mihomo فایل YAML انتخاب کنید" }
            mihomoYamlText(file)
        }
        Engine.XRAY -> {
            require(file.extension.lowercase() == "json") { "برای Xray فایل JSON انتخاب کنید" }
            val text = file.readText().trim()
            require(text.startsWith("{") && text.endsWith("}")) { "ساختار JSON معتبر نیست" }
        }
    }
}

internal class CoreRunner {
    private var process: Process? = null
    private val home = File(System.getProperty("user.home"), ".novax").apply { mkdirs() }
    private val proxyBackup = File(home, "windows-proxy-backup.txt")
    private val proxyKey = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings"

    companion object {
        private val homeDir = File(System.getProperty("user.home"), ".novax").apply { mkdirs() }
        private val coresDir = File(homeDir, "cores").apply { mkdirs() }
        private val readyMarker = File(coresDir, ".ready")
        private val lock = Any()

        private fun coreName(engine: Engine): String = when (engine) {
            Engine.XRAY, Engine.WIREGUARD -> "xray.exe"
            Engine.CLASH -> "mihomo.exe"
            Engine.SINGBOX -> "sing-box.exe"
        }

        private fun coreFile(engine: Engine): File = File(coresDir, coreName(engine))

        private fun allCoresPresent(): Boolean =
            listOf(Engine.XRAY, Engine.CLASH, Engine.SINGBOX).all { coreFile(it).isFile && coreFile(it).length() > 0L }

        private fun readyFingerprint(): String =
            listOf(Engine.XRAY, Engine.CLASH, Engine.SINGBOX).joinToString("|") {
                val f = coreFile(it)
                "${coreName(it)}:${f.length()}:${f.lastModified()}"
            }

        private fun isAlreadyReady(): Boolean {
            if (!allCoresPresent() || !readyMarker.isFile) return false
            return readyMarker.readText().trim() == readyFingerprint()
        }

        private fun markReady() {
            readyMarker.writeText(readyFingerprint())
        }

        /** Extract one core from the package into ~/.novax/cores (or reuse if already there). */
        fun ensureCoreFile(engine: Engine): File = synchronized(lock) {
            val target = coreFile(engine)
            if (target.isFile && target.length() > 0L) return target
            // Prefer a core sitting next to the exe (installer / portable layout), else classpath bundle.
            val beside = File(File(System.getProperty("user.dir", ".")), "cores/${coreName(engine)}")
            if (beside.isFile && beside.length() > 0L) {
                target.parentFile.mkdirs()
                beside.copyTo(target, overwrite = true)
                target.setExecutable(true)
                return target
            }
            val stream = CoreRunner::class.java.classLoader.getResourceAsStream("cores/${coreName(engine)}")
                ?: error("هسته ${coreName(engine)} داخل بسته برنامه پیدا نشد")
            target.parentFile.mkdirs()
            stream.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
            target.setExecutable(true)
            return target
        }

        /**
         * Called from main() on a background thread before the window shows.
         * Second launch is near-instant (marker + files already present).
         * First launch extracts and runs a 1s version probe so Defender scans offline.
         */
        fun prepareCoresAtStartup() = synchronized(lock) {
            if (isAlreadyReady()) return
            for (engine in listOf(Engine.XRAY, Engine.CLASH, Engine.SINGBOX)) {
                runCatching {
                    val bin = ensureCoreFile(engine)
                    val args = when (engine) {
                        Engine.XRAY, Engine.WIREGUARD -> listOf(bin.absolutePath, "version")
                        Engine.CLASH -> listOf(bin.absolutePath, "-v")
                        Engine.SINGBOX -> listOf(bin.absolutePath, "version")
                    }
                    val p = ProcessBuilder(args).redirectErrorStream(true).start()
                    // Drain quickly; don't hang startup longer than needed.
                    Thread {
                        runCatching { p.inputStream.bufferedReader().readText() }
                    }.apply { isDaemon = true; start() }
                    if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly()
                }
            }
            if (allCoresPresent()) markReady()
        }
    }

    @Synchronized
    private fun installBundledCore(engine: Engine): File = ensureCoreFile(engine)

    /** Measures real HTTPS latency through the selected Xray outbound, not just the TCP handshake. */
    fun probeXray(config: File, proxyPort: Int): Long {
        val binary = installBundledCore(Engine.XRAY)
        val log = File(home, "probe-xray-$proxyPort.log")
        val probe = ProcessBuilder(binary.absolutePath, "run", "-c", config.absolutePath)
            .directory(config.absoluteFile.parentFile ?: home)
            .redirectErrorStream(true)
            .redirectOutput(log)
            .start()
        try {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            var ready = false
            while (System.nanoTime() < deadline) {
                if (!probe.isAlive) {
                    val detail = log.takeIf { it.isFile }?.readText()?.takeLast(2500).orEmpty()
                    error("هستهٔ تست متوقف شد: ${detail.ifBlank { log.absolutePath }}")
                }
                ready = runCatching {
                    Socket().use { it.connect(InetSocketAddress("127.0.0.1", proxyPort), 120) }
                    true
                }.getOrDefault(false)
                if (ready) break
                Thread.sleep(45)
            }
            check(ready) { "پروکسی آزمایشی در زمان مقرر آماده نشد." }
            val started = System.nanoTime()
            val connection = (java.net.URL("https://www.gstatic.com/generate_204").openConnection(
                java.net.Proxy(java.net.Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort))
            ) as java.net.HttpURLConnection)
            connection.connectTimeout = 2_500
            connection.readTimeout = 2_500
            connection.instanceFollowRedirects = false
            try {
                val code = connection.responseCode
                check(code in 200..399) { "تست HTTP پاسخ نامعتبر داد: $code" }
                return (System.nanoTime() - started) / 1_000_000
            } finally { connection.disconnect() }
        } finally {
            probe.destroy()
            if (!probe.waitFor(1, TimeUnit.SECONDS)) probe.destroyForcibly()
        }
    }

    /** Fast config check; 5s cap so a bad profile fails quickly instead of blocking Connect. */
    private fun preflight(args: List<String>, dir: File, logName: String, what: String) {
        val checkLog = File(home, logName)
        val checker = ProcessBuilder(args).directory(dir)
            .redirectErrorStream(true).redirectOutput(checkLog).start()
        if (!checker.waitFor(5, TimeUnit.SECONDS)) {
            checker.destroyForcibly()
            error("اعتبارسنجی $what بیش از ۵ ثانیه طول کشید؛ گزارش: ${checkLog.absolutePath}")
        }
        if (checker.exitValue() != 0) {
            val detail = checkLog.takeIf { it.isFile }?.readText()?.takeLast(4000).orEmpty()
            error("هسته کانفیگ را نپذیرفت: ${detail.ifBlank { checkLog.absolutePath }}")
        }
    }

    fun start(engine: Engine, config: File, tun: Boolean, port: Int) {
        check(process?.isAlive != true) { "یک هسته از قبل فعال است" }
        require(!tun || engine == Engine.CLASH || engine == Engine.SINGBOX) { "TUN فقط توسط Mihomo و sing-box پشتیبانی می‌شود" }
        val binary = installBundledCore(engine)
        val target = File(home, when (engine) {
            Engine.XRAY -> "config.json"
            Engine.CLASH -> "config.yaml"
            Engine.SINGBOX -> "config-singbox.json"
            Engine.WIREGUARD -> "config-wireguard.json"
        })
        when (engine) {
            Engine.CLASH -> {
                @Suppress("UNCHECKED_CAST")
                val root = Yaml().load<MutableMap<String, Any?>>(mihomoYamlText(config))
                if (root["mixed-port"] == null && root["port"] == null && root["socks-port"] == null) {
                    root["mixed-port"] = port
                }
                if (tun) {
                    @Suppress("UNCHECKED_CAST")
                    val tunConfig = (root["tun"] as? MutableMap<String, Any?>) ?: linkedMapOf<String, Any?>().also { root["tun"] = it }
                    tunConfig["enable"] = true
                    tunConfig.putIfAbsent("device", "NovaX-TUN")
                    tunConfig.putIfAbsent("stack", "system")
                    tunConfig.putIfAbsent("auto-route", true)
                    tunConfig.putIfAbsent("strict-route", true)
                    check(isAdministrator()) { "حالت TUN به دسترسی مدیر (Administrator) نیاز دارد. روی NovaX راست‌کلیک کن و «Run as administrator» را بزن، یا حالت TUN را خاموش کن." }
                }
                target.writeText(Yaml().dump(root))
            }
            Engine.XRAY -> target.writeText(xrayConfigText(config, port))
            Engine.SINGBOX -> {
                target.writeText(singBoxConfigText(config, tun, port))
                if (tun) check(isAdministrator()) { "حالت TUN به دسترسی مدیر (Administrator) نیاز دارد. روی NovaX راست‌کلیک کن و «Run as administrator» را بزن، یا حالت TUN را خاموش کن." }
            }
            Engine.WIREGUARD -> target.writeText(wireGuardXrayConfig(config.readText(), port))
        }
        // Mihomo keeps relative provider/cache paths next to the imported profile; the YAML itself is
        // copied into the app workspace so the user's file is never modified. Other engines run from home.
        val runDir = if (engine == Engine.CLASH || engine == Engine.XRAY) (config.absoluteFile.parentFile ?: home) else home
        val singBoxData = File(home, "singbox").apply { mkdirs() }
        val args = when (engine) {
            Engine.XRAY, Engine.WIREGUARD -> listOf(binary.absolutePath, "run", "-c", target.absolutePath)
            Engine.CLASH -> listOf(binary.absolutePath, "-d", runDir.absolutePath, "-f", target.absolutePath)
            Engine.SINGBOX -> listOf(binary.absolutePath, "run", "-c", target.absolutePath, "-D", singBoxData.absolutePath)
        }

        val logFile = File(home, "core.log")
        // Preflight only once per config content; skip on reconnect of the same file for instant toggle.
        val checkKey = engine.name + target.readText().hashCode()
        if (checkKey !in validatedConfigs) when (engine) {
            Engine.CLASH -> preflight(listOf(binary.absolutePath, "-t", "-d", runDir.absolutePath, "-f", target.absolutePath), runDir, "mihomo-check.log", "YAML")
            Engine.SINGBOX -> preflight(listOf(binary.absolutePath, "check", "-c", target.absolutePath, "-D", singBoxData.absolutePath), home, "singbox-check.log", "JSON")
            else -> {}
        }
        validatedConfigs += checkKey

        process = ProcessBuilder(args).directory(runDir).redirectErrorStream(true)
            .redirectOutput(logFile).start()
        // Core is already warmed; local inbound is usually up in <100ms. Cap at 800ms.
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(800)
        while (process?.isAlive == true && System.nanoTime() < deadline) {
            val open = runCatching {
                java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", port), 30) }
            }.isSuccess
            if (open) break
            Thread.sleep(15)
        }
        check(process?.isAlive == true) {
            val detail = logFile.takeIf { it.isFile }?.readText()?.takeLast(4000).orEmpty()
            "هسته پس از شروع متوقف شد: ${detail.ifBlank { logFile.absolutePath }}"
        }
    }

    private val validatedConfigs = mutableSetOf<String>()

    private fun backupProxyIfNeeded() {
        if (proxyBackup.exists()) return
        val enable = registryValue("ProxyEnable") ?: "0"
        val server = registryValue("ProxyServer") ?: ""
        val override = registryValue("ProxyOverride") ?: ""
        proxyBackup.writeText("$enable\n$server\n$override")
    }

    /** v2rayN "Set system proxy": point Windows at the local core inbound. */
    fun enableSystemProxy(port: Int) {
        require(port in 1..65535) { "پورت باید بین 1 و 65535 باشد" }
        check(process?.isAlive == true) { "ابتدا هسته را اجرا کنید" }
        backupProxyIfNeeded()
        regAdd("ProxyEnable", "REG_DWORD", "1")
        regAdd("ProxyServer", "REG_SZ", "127.0.0.1:$port")
        regAdd("ProxyOverride", "REG_SZ", "<local>")
        notifyProxyChange()
    }

    /** v2rayN "Clear system proxy": turn Windows proxy off (keeps a backup for disconnect restore). */
    fun clearSystemProxyOnly() {
        backupProxyIfNeeded()
        regAdd("ProxyEnable", "REG_DWORD", "0")
        notifyProxyChange()
    }

    fun stop() {
        process?.let { running ->
            running.destroy()
            if (!running.waitFor(1, TimeUnit.SECONDS)) running.destroyForcibly()
        }
        process = null
        // Restore proxy off the critical path so Disconnect feels instant.
        Thread({ runCatching { restoreSystemProxy() } }, "novax-proxy-restore").apply { isDaemon = true; start() }
    }

    fun restoreSystemProxy() {
        if (!proxyBackup.isFile) return
        val values = proxyBackup.readLines()
        if (values.isNotEmpty()) {
            val enabled = values[0].toIntOrNull() ?: 0
            val server = values.getOrElse(1) { "" }
            val override = values.getOrElse(2) { "" }
            regAdd("ProxyEnable", "REG_DWORD", enabled.toString())
            if (server.isBlank()) regDelete("ProxyServer") else regAdd("ProxyServer", "REG_SZ", server)
            if (override.isBlank()) regDelete("ProxyOverride") else regAdd("ProxyOverride", "REG_SZ", override)
            notifyProxyChange()
        }
        proxyBackup.delete()
    }

    private fun registryValue(name: String): String? {
        val p = ProcessBuilder("reg.exe", "query", proxyKey, "/v", name).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(2, TimeUnit.SECONDS)
        return out.lineSequence().firstOrNull { it.contains(name) }?.trim()?.split(Regex("\\s+"))?.lastOrNull()
    }

    private fun regAdd(name: String, type: String, value: String) {
        val p = ProcessBuilder("reg.exe", "add", proxyKey, "/v", name, "/t", type, "/d", value, "/f")
            .redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor(3, TimeUnit.SECONDS) && p.exitValue() == 0) { "تنظیم پراکسی Windows ناموفق بود: $out" }
    }

    private fun regDelete(name: String) {
        val p = ProcessBuilder("reg.exe", "delete", proxyKey, "/v", name, "/f")
            .redirectErrorStream(true).start()
        p.inputStream.bufferedReader().readText()
        p.waitFor(2, TimeUnit.SECONDS)
    }

    /** Tell WinINet that proxy settings changed — one short PowerShell call instead of two heavy ones. */
    private fun notifyProxyChange() {
        runCatching {
            val p = ProcessBuilder(
                "powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                "Add-Type -Namespace W -Name N -MemberDefinition '[DllImport(\"wininet.dll\")]public static extern bool InternetSetOption(IntPtr h,int o,IntPtr b,int l);';[W.N]::InternetSetOption([IntPtr]::Zero,39,[IntPtr]::Zero,0);[W.N]::InternetSetOption([IntPtr]::Zero,37,[IntPtr]::Zero,0)",
            ).redirectErrorStream(true).start()
            p.inputStream.bufferedReader().readText()
            p.waitFor(3, TimeUnit.SECONDS)
        }
    }

    private fun isAdministrator(): Boolean = try {
        // net session is faster than a full PowerShell identity check.
        val p = ProcessBuilder("net", "session").redirectErrorStream(true).start()
        p.inputStream.bufferedReader().readText()
        p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0
    } catch (_: Exception) { false }
}


internal data class DesktopSubscription(val id: String, val name: String, val url: String)
internal data class DesktopNode(
    val id: String, val name: String, val raw: String, val kind: String,
    val host: String, val port: Int,
)

internal object DesktopSubscriptionStore {
    private val home get() = File(System.getProperty("user.home"), ".novax").apply { mkdirs() }
    private val subscriptionsFile get() = File(home, "subscriptions.txt")
    private fun nodeFile(id: String) = File(File(home, "subscriptions"), "$id.txt")
    private val encoder get() = Base64.getUrlEncoder().withoutPadding()
    private val decoder get() = Base64.getUrlDecoder()
    private fun enc(value: String) = encoder.encodeToString(value.toByteArray(Charsets.UTF_8))
    private fun dec(value: String) = String(decoder.decode(value), Charsets.UTF_8)

    fun loadSubscriptions(): List<DesktopSubscription> = runCatching {
        subscriptionsFile.readLines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size != 3) null else DesktopSubscription(dec(p[0]), dec(p[1]), dec(p[2]))
        }
    }.getOrDefault(emptyList())

    private fun saveSubscriptions(items: List<DesktopSubscription>) {
        subscriptionsFile.writeText(items.joinToString("\n") { "${enc(it.id)}\t${enc(it.name)}\t${enc(it.url)}" })
    }

    fun loadSelected(items: List<DesktopSubscription>): String =
        runCatching { File(home, "selected-subscription.txt").readText().trim() }.getOrNull()
            ?.takeIf { id -> items.any { it.id == id } } ?: items.firstOrNull()?.id.orEmpty()

    fun saveSelected(id: String) { File(home, "selected-subscription.txt").writeText(id) }

    fun addSubscription(items: List<DesktopSubscription>, name: String, url: String): Pair<List<DesktopSubscription>, DesktopSubscription> {
        val existing = items.firstOrNull { it.url == url }
        if (existing != null) return items to existing
        val sub = DesktopSubscription(java.util.UUID.randomUUID().toString(), name.ifBlank { runCatching { java.net.URI(url).host }.getOrDefault(url) }, url)
        val next = items + sub
        saveSubscriptions(next)
        return next to sub
    }

    fun moveSubscription(items: List<DesktopSubscription>, id: String, direction: Int): List<DesktopSubscription> {
        val next = items.toMutableList()
        val from = next.indexOfFirst { it.id == id }
        if (from < 0) return items
        val to = (from + direction.coerceIn(-1, 1)).coerceIn(0, next.lastIndex)
        if (from == to) return items
        val entry = next.removeAt(from)
        next.add(to, entry)
        saveSubscriptions(next)
        return next
    }

    fun deleteSubscription(items: List<DesktopSubscription>, id: String): List<DesktopSubscription> {
        val next = items.filterNot { it.id == id }
        saveSubscriptions(next)
        nodeFile(id).delete()
        return next
    }

    fun loadNodes(id: String): List<DesktopNode> = runCatching {
        nodeFile(id).readLines().mapNotNull { line: String ->
            val p = line.split('\t')
            if (p.size != 6) null else DesktopNode(dec(p[0]), dec(p[1]), dec(p[2]), dec(p[3]), dec(p[4]), p[5].toIntOrNull() ?: 0)
        }
    }.getOrDefault(emptyList())

    private fun saveNodes(id: String, nodes: List<DesktopNode>) {
        nodeFile(id).parentFile.mkdirs()
        nodeFile(id).writeText(nodes.joinToString("\n") {
            listOf(enc(it.id), enc(it.name), enc(it.raw), enc(it.kind), enc(it.host), it.port.toString()).joinToString("\t")
        })
    }

    fun refresh(sub: DesktopSubscription): List<DesktopNode> {
        val connection = java.net.URL(sub.url).openConnection() as java.net.HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 25_000
        connection.instanceFollowRedirects = true
        connection.requestMethod = "GET"
        connection.setRequestProperty("User-Agent", "NovaX/1.1.343")
        connection.setRequestProperty("Accept", "application/yaml, text/yaml, application/x-yaml, text/plain, application/json, */*")
        connection.setRequestProperty("Cache-Control", "no-cache")
        val bytes = try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val out = java.io.ByteArrayOutputStream()
            stream?.use { input ->
                val buffer = ByteArray(16_384)
                var total = 0
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    require(total <= 8_000_000) { "اشتراک بیش از حد بزرگ است" }
                    out.write(buffer, 0, n)
                }
            }
            require(code in 200..299) { "دریافت اشتراک ناموفق بود (HTTP " + code + ")" }
            out.toByteArray()
        } finally { connection.disconnect() }
        val raw = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").trim()
        require(raw.isNotBlank()) { "سرور اشتراک پاسخ خالی برگرداند" }
        val lower = raw.lowercase()
        require(!lower.startsWith("<!doctype html") && !lower.startsWith("<html")) {
            "سرور به‌جای محتوای اشتراک، صفحهٔ HTML برگرداند"
        }
        val body = decodeSubscriptionBody(raw)
        val parsed = parseNodes(body).distinctBy { it.kind + "\u0000" + it.raw }
        require(parsed.isNotEmpty()) { "هیچ کانفیگ YAML، JSON یا لینک پشتیبانی‌شده‌ای در اشتراک پیدا نشد" }
        val previous = loadNodes(sub.id).associateBy { it.kind + "\u0000" + it.raw }
        val nodes = parsed.map { fresh -> previous[fresh.kind + "\u0000" + fresh.raw]?.let { fresh.copy(id = it.id) } ?: fresh }
        saveNodes(sub.id, nodes)
        return nodes
    }

    private fun decodeSubscriptionBody(source: String): String {
        val raw = source.removePrefix("\uFEFF").trim()
        fun looksLikePayload(value: String): Boolean {
            val text = value.removePrefix("\uFEFF").trim()
            if (text.isEmpty()) return false
            if (text.startsWith("{") || text.startsWith("[")) return true
            if (text.contains("[Interface]", true) && text.contains("[Peer]", true)) return true
            if (Regex("(?im)^\\s*(proxies|proxy-groups|proxy-providers|rules|rule-providers|outbounds|endpoints|mixed-port|port|dns|tun)\\s*:").containsMatchIn(text)) return true
            if (Regex("(?i)(vless|vmess|trojan|ss|hysteria2|tuic|anytls|socks|https?)://").containsMatchIn(text)) return true
            return false
        }
        if (looksLikePayload(raw)) return raw
        val compact = raw.filterNot(Char::isWhitespace)
        val candidates = listOf(
            runCatching { String(Base64.getDecoder().decode(compact), Charsets.UTF_8) }.getOrNull(),
            runCatching { String(Base64.getUrlDecoder().decode(compact), Charsets.UTF_8) }.getOrNull(),
            runCatching { String(Base64.getMimeDecoder().decode(compact), Charsets.UTF_8) }.getOrNull(),
        )
        return candidates.firstOrNull { it != null && looksLikePayload(it) }?.removePrefix("\uFEFF")?.trim()
            ?: error("پاسخ سرور نه YAML/JSON معتبر است و نه اشتراک Base64 قابل‌خواندن")
    }

    private fun parseNodes(body: String): List<DesktopNode> {
        XraySplit.split(body)?.let { if (it.isNotEmpty()) return it }
        val yamlRoot = runCatching { org.yaml.snakeyaml.Yaml().load<Any>(body) as? Map<*, *> }.getOrNull()
        if (yamlRoot != null && (yamlRoot["proxies"] is List<*> ||
                yamlRoot["proxy-providers"] is Map<*, *> || yamlRoot["proxy-groups"] is List<*> ||
                yamlRoot["rules"] is List<*> || yamlRoot["rule-providers"] is Map<*, *>)) {
            val proxies = (yamlRoot["proxies"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
            val converted = proxies.mapNotNull { clashProxyToSingBoxNode(it) }
            val hasComplexRouting = (yamlRoot["proxy-groups"] as? List<*>)?.isNotEmpty() == true ||
                (yamlRoot["rules"] as? List<*>)?.isNotEmpty() == true ||
                (yamlRoot["proxy-providers"] as? Map<*, *>)?.isNotEmpty() == true ||
                (yamlRoot["rule-providers"] as? Map<*, *>)?.isNotEmpty() == true ||
                converted.size < proxies.size
            val full = if (converted.isEmpty() || hasComplexRouting) listOf(
                DesktopNode(java.util.UUID.randomUUID().toString(),
                    yamlRoot["name"]?.toString()?.ifBlank { "پروفایل کامل Mihomo" } ?: "پروفایل کامل Mihomo",
                    body, "yaml", "Mihomo", 0)
            ) else emptyList()
            return converted + full
        }
        val links = Regex("(?i)(?:vless|vmess|trojan|ss|hysteria2|tuic|anytls|socks|https?)://[^\\s<>\\\"']+")
            .findAll(body).map { it.value.trim().trimEnd(',', ';') }.distinct().toList()
        if (links.isNotEmpty()) return links.mapNotNull { parseShare(it) }
        val ext = when {
            body.startsWith("{") || body.startsWith("[") -> "json"
            body.contains("[Interface]", true) && body.contains("[Peer]", true) -> "conf"
            else -> "yaml"
        }
        val name = if (ext == "yaml") "اشتراک کامل Mihomo" else if (ext == "conf") "WireGuard" else "کانفیگ JSON"
        val (host, port) = runCatching {
            val root = org.yaml.snakeyaml.Yaml().load<Any>(body) as? Map<*, *> ?: emptyMap<Any, Any>()
            val outs = root["outbounds"] as? List<*> ?: emptyList<Any>()
            val out = outs.filterIsInstance<Map<*, *>>().firstOrNull()
            (out?.get("server")?.toString() ?: "کانفیگ") to ((out?.get("server_port") as? Number)?.toInt() ?: 0)
        }.getOrDefault("کانفیگ" to 0)
        return listOf(DesktopNode(java.util.UUID.randomUUID().toString(), name, body, ext, host, port))
    }

    private fun clashProxyToSingBoxNode(node: Map<*, *>): DesktopNode? = runCatching {
        fun value(key: String) = node[key]?.toString().orEmpty()
        fun nested(key: String) = node[key] as? Map<*, *> ?: emptyMap<Any, Any>()
        fun flag(key: String) = value(key).equals("true", true) || value(key) == "1"
        fun number(key: String, default: Int = 0) = (node[key] as? Number)?.toInt() ?: value(key).toIntOrNull() ?: default
        fun listValue(raw: Any?): List<String> = when (raw) {
            is List<*> -> raw.mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }
            null -> emptyList()
            else -> raw.toString().split(',').map(String::trim).filter(String::isNotEmpty)
        }

        val kind = value("type").lowercase()
        val host = value("server")
        val port = number("port")
        require(host.isNotBlank() && port in 1..65535)
        val tag = value("name").ifBlank { host + ":" + port }
        val outboundType = when (kind) {
            "socks5" -> "socks"
            "ss" -> "shadowsocks"
            else -> kind
        }
        require(outboundType in setOf("vless", "vmess", "trojan", "shadowsocks", "socks", "http", "hysteria2", "tuic", "anytls"))
        val outbound = linkedMapOf<String, Any?>(
            "type" to outboundType, "tag" to tag, "server" to host, "server_port" to port,
        )
        when (kind) {
            "vless" -> {
                val uuid = value("uuid")
                require(uuid.isNotBlank())
                outbound["uuid"] = uuid
                value("flow").takeIf(String::isNotBlank)?.let { outbound["flow"] = it }
            }
            "vmess" -> {
                val uuid = value("uuid")
                require(uuid.isNotBlank())
                outbound["uuid"] = uuid
                outbound["security"] = value("cipher").ifBlank { "auto" }
                outbound["alter_id"] = number("alterId", number("alter-id", 0))
            }
            "trojan", "anytls" -> {
                val password = value("password")
                require(password.isNotBlank())
                outbound["password"] = password
            }
            "ss" -> {
                val method = value("cipher").ifBlank { value("method") }
                val password = value("password")
                require(method.isNotBlank() && password.isNotBlank())
                require(value("plugin").isBlank()) { "پلاگین Shadowsocks در تبدیل sing-box پشتیبانی نمی‌شود" }
                outbound["method"] = method
                outbound["password"] = password
            }
            "socks5", "http" -> {
                value("username").takeIf(String::isNotBlank)?.let { outbound["username"] = it }
                value("password").takeIf(String::isNotBlank)?.let { outbound["password"] = it }
            }
            "hysteria2" -> {
                val password = value("password").ifBlank { value("auth") }
                require(password.isNotBlank())
                outbound["password"] = password
                val obfs = nested("obfs")
                if (obfs.isNotEmpty()) {
                    val obfsType = obfs["type"]?.toString().orEmpty()
                    val obfsPassword = obfs["password"]?.toString().orEmpty()
                    if (obfsType.isNotBlank() && obfsPassword.isNotBlank()) outbound["obfs"] = linkedMapOf("type" to obfsType, "password" to obfsPassword)
                }
                value("up").toIntOrNull()?.let { outbound["up_mbps"] = it }
                value("down").toIntOrNull()?.let { outbound["down_mbps"] = it }
            }
            "tuic" -> {
                val uuid = value("uuid")
                val password = value("password")
                require(uuid.isNotBlank() && password.isNotBlank())
                outbound["uuid"] = uuid
                outbound["password"] = password
                outbound["congestion_control"] = value("congestion-controller").ifBlank { "bbr" }
                outbound["udp_relay_mode"] = value("udp-relay-mode").ifBlank { "native" }
                if (flag("reduce-rtt")) outbound["zero_rtt_handshake"] = true
            }
        }

        val tlsMap = nested("tls")
        val reality = nested("reality-opts")
        val tlsEnabled = node["tls"] == true || tlsMap["enabled"] == true ||
            value("servername").isNotBlank() || value("sni").isNotBlank() ||
            kind in setOf("trojan", "hysteria2", "tuic", "anytls")
        if (tlsEnabled || reality.isNotEmpty()) {
            val tls = linkedMapOf<String, Any?>("enabled" to true)
            val serverName = value("servername").ifBlank { value("sni") }
                .ifBlank { tlsMap["server_name"]?.toString().orEmpty() }.ifBlank { host }
            tls["server_name"] = serverName
            if (flag("skip-cert-verify") || tlsMap["insecure"] == true) tls["insecure"] = true
            val alpn = listValue(node["alpn"]).ifEmpty { listValue(tlsMap["alpn"]) }
            if (alpn.isNotEmpty()) tls["alpn"] = alpn
            val fingerprint = value("client-fingerprint").ifBlank { tlsMap["fingerprint"]?.toString().orEmpty() }
            if (fingerprint.isNotBlank()) tls["utls"] = linkedMapOf("enabled" to true, "fingerprint" to fingerprint)
            if (reality.isNotEmpty()) {
                val publicKey = reality["public-key"]?.toString().orEmpty()
                require(publicKey.isNotBlank()) { "Reality public-key موجود نیست" }
                tls["reality"] = linkedMapOf(
                    "enabled" to true,
                    "public_key" to publicKey,
                    "short_id" to reality["short-id"]?.toString().orEmpty(),
                )
            }
            outbound["tls"] = tls
        }

        val network = value("network").ifBlank { "tcp" }.lowercase()
        val ws = nested("ws-opts")
        val grpc = nested("grpc-opts")
        val xh = nested("xhttp-opts")
        when (network) {
            "tcp", "raw" -> Unit
            "ws" -> {
                val transport = linkedMapOf<String, Any?>("type" to "ws")
                ws["path"]?.toString()?.takeIf(String::isNotBlank)?.let { transport["path"] = it }
                val headers = ws["headers"] as? Map<*, *> ?: emptyMap<Any, Any>()
                val wsHost = headers["Host"]?.toString() ?: headers["host"]?.toString().orEmpty()
                if (wsHost.isNotBlank()) transport["headers"] = linkedMapOf("Host" to wsHost)
                outbound["transport"] = transport
            }
            "grpc" -> outbound["transport"] = linkedMapOf(
                "type" to "grpc",
                "service_name" to (grpc["grpc-service-name"]?.toString() ?: grpc["service-name"]?.toString().orEmpty()),
            )
            "httpupgrade" -> {
                val transport = linkedMapOf<String, Any?>("type" to "httpupgrade")
                ws["path"]?.toString()?.takeIf(String::isNotBlank)?.let { transport["path"] = it }
                val headers = ws["headers"] as? Map<*, *> ?: emptyMap<Any, Any>()
                val wsHost = headers["Host"]?.toString() ?: headers["host"]?.toString().orEmpty()
                if (wsHost.isNotBlank()) transport["host"] = wsHost
                outbound["transport"] = transport
            }
            else -> error("انتقال " + network + " در تبدیل sing-box پشتیبانی نمی‌شود")
        }

        val config = linkedMapOf<String, Any?>(
            "log" to linkedMapOf("level" to "warn"),
            "outbounds" to listOf(outbound, linkedMapOf("type" to "direct", "tag" to "direct")),
            "route" to linkedMapOf("final" to tag),
        )
        DesktopNode(java.util.UUID.randomUUID().toString(), tag, toJson(config), "singbox", host, port)
    }.getOrNull()

    private fun parseShare(link: String): DesktopNode? = runCatching {
        val scheme = link.substringBefore("://").lowercase()
        var host = ""
        var port = 443
        var name = ""
        when (scheme) {
            "vmess" -> {
                val raw = link.substringAfter("://").substringBefore('#')
                val decoded = String(Base64.getMimeDecoder().decode(raw.filterNot(Char::isWhitespace)), Charsets.UTF_8)
                val m = org.yaml.snakeyaml.Yaml().load<Any>(decoded) as Map<*, *>
                host = m["add"]?.toString().orEmpty()
                port = m["port"]?.toString()?.toIntOrNull() ?: 443
                name = m["ps"]?.toString().orEmpty()
            }
            "vless", "trojan" -> {
                val u = java.net.URI(link.substringBefore('#'))
                host = u.host.orEmpty()
                port = if (u.port > 0) u.port else 443
                name = link.substringAfter('#', "").let { java.net.URLDecoder.decode(it, "UTF-8") }
            }
            "ss" -> {
                val body = link.substringAfter("://").substringBefore('#').substringBefore('?')
                val endpoint = body.substringAfterLast('@', "")
                if (endpoint.isNotBlank()) {
                    val u = java.net.URI("ss://x@$endpoint")
                    host = u.host.orEmpty(); port = if (u.port > 0) u.port else 443
                } else {
                    val decoded = String(Base64.getMimeDecoder().decode(body), Charsets.UTF_8)
                    val ep = decoded.substringAfterLast('@')
                    val u = java.net.URI("ss://x@$ep")
                    host = u.host.orEmpty(); port = if (u.port > 0) u.port else 443
                }
                name = link.substringAfter('#', "").let { java.net.URLDecoder.decode(it, "UTF-8") }
            }
        }
        require(host.isNotBlank() && port in 1..65535)
        DesktopNode(java.util.UUID.randomUUID().toString(), name.ifBlank { "$host:$port" }, link, "share", host, port)
    }.getOrNull()

    fun materializeShare(link: String, localPort: Int): File {
        val node = parseShare(link) ?: error("کانفیگ اشتراک قابل تبدیل نیست")
        return materialize(node, localPort)
    }

    fun materialize(node: DesktopNode, localPort: Int): File {
        val ext = when (node.kind) { "yaml" -> "yaml"; "conf" -> "conf"; "json" -> "json"; else -> "json" }
        val dir = File(home, "subscription-configs").apply { mkdirs() }
        val file = File(dir, node.id + "." + ext)
        val content = if (node.kind == "share") shareToXray(node.raw, localPort) else node.raw
        file.writeText(content)
        return file
    }

    private fun shareToXray(link: String, localPort: Int): String {
        val scheme = link.substringBefore("://").lowercase()
        val q = linkedMapOf<String, String>()
        fun decode(v: String) = runCatching { java.net.URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
        fun query(raw: String) { raw.split('&').filter { it.isNotBlank() }.forEach { q[it.substringBefore('=')] = decode(it.substringAfter('=', "")) } }
        var host = ""; var port = 443; var name = ""
        var user = ""; var password = ""; var method = "aes-128-gcm"
        var network = "tcp"; var security = "none"; var sni = ""; var wsHost = ""; var path = ""; var service = ""; var flow = ""; var fp = "chrome"; var pbk = ""; var sid = ""; var spx = ""; var alpn = ""; var mode = ""; var allowInsecure = false
        if (scheme == "vmess") {
            val decoded = String(Base64.getMimeDecoder().decode(link.substringAfter("://").substringBefore('#').filterNot(Char::isWhitespace)), Charsets.UTF_8)
            val m = org.yaml.snakeyaml.Yaml().load<Any>(decoded) as Map<*, *>
            host = m["add"]?.toString().orEmpty(); port = m["port"]?.toString()?.toIntOrNull() ?: 443
            user = m["id"]?.toString().orEmpty(); name = m["ps"]?.toString().orEmpty()
            network = m["net"]?.toString()?.ifBlank { "tcp" } ?: "tcp"
            security = if (m["tls"]?.toString() == "tls") "tls" else "none"
            sni = m["sni"]?.toString().orEmpty(); wsHost = m["host"]?.toString().orEmpty(); path = m["path"]?.toString().orEmpty()
            method = m["scy"]?.toString()?.ifBlank { "auto" } ?: "auto"
            alpn = m["alpn"]?.toString().orEmpty()
            allowInsecure = m["allowInsecure"]?.toString() in listOf("1", "true")
        } else if (scheme == "ss") {
            val body = link.substringAfter("://").substringBefore('#').substringBefore('?')
            val auth = body.substringBeforeLast('@', "")
            val endpoint = body.substringAfterLast('@')
            val creds = if (auth.isNotBlank()) {
                val decoded = if (auth.contains(':')) auth else String(Base64.getMimeDecoder().decode(auth), Charsets.UTF_8)
                decoded
            } else {
                val decoded = String(Base64.getMimeDecoder().decode(body), Charsets.UTF_8)
                decoded.substringBeforeLast('@')
            }
            method = creds.substringBefore(':'); password = creds.substringAfter(':')
            val uri = java.net.URI("ss://x@" + endpoint)
            host = uri.host.orEmpty(); port = if (uri.port > 0) uri.port else 443
            name = link.substringAfter('#', "").let { decode(it) }
        } else {
            val uri = java.net.URI(link.substringBefore('#'))
            host = uri.host.orEmpty(); port = if (uri.port > 0) uri.port else 443
            user = decode(uri.rawUserInfo.orEmpty())
            name = link.substringAfter('#', "").let { decode(it) }
            val rawQuery = uri.rawQuery.orEmpty()
            query(rawQuery)
            network = q["type"] ?: "tcp"; security = q["security"] ?: if (scheme == "trojan") "tls" else "none"
            sni = q["sni"] ?: q["peer"].orEmpty(); wsHost = q["host"].orEmpty(); path = q["path"].orEmpty()
            service = q["serviceName"].orEmpty(); flow = q["flow"].orEmpty(); fp = q["fp"] ?: "chrome"
            pbk = q["pbk"].orEmpty(); sid = q["sid"].orEmpty(); spx = q["spx"].orEmpty()
            alpn = q["alpn"].orEmpty(); mode = q["mode"].orEmpty()
            allowInsecure = q["allowInsecure"] in listOf("1", "true") || q["insecure"] in listOf("1", "true") || q["skip-cert-verify"] == "true"
            password = user
        }
        require(host.isNotBlank() && port in 1..65535)
        val stream = linkedMapOf<String, Any>("network" to network, "security" to security)
        if (security == "tls") stream["tlsSettings"] = linkedMapOf<String, Any>(
            "serverName" to sni.ifBlank { host }, "allowInsecure" to allowInsecure, "fingerprint" to fp,
        )
        if (security == "reality") stream["realitySettings"] = linkedMapOf<String, Any>(
            "serverName" to sni.ifBlank { host }, "fingerprint" to fp, "publicKey" to pbk, "shortId" to sid, "spiderX" to spx,
        )
        if (security == "tls" && alpn.isNotBlank()) {
            @Suppress("UNCHECKED_CAST")
            (stream["tlsSettings"] as? MutableMap<String, Any>)?.set("alpn", alpn.split(',').map(String::trim))
        }
        if (network == "ws") stream["wsSettings"] = linkedMapOf<String, Any>(
            "path" to path, "headers" to if (wsHost.isBlank()) emptyMap<String, String>() else mapOf("Host" to wsHost),
        )
        if (network == "grpc") stream["grpcSettings"] = linkedMapOf<String, Any>("serviceName" to service.ifBlank { path })
        if (network == "xhttp") stream["xhttpSettings"] = linkedMapOf<String, Any>("path" to path, "host" to wsHost, "mode" to mode.ifBlank { "auto" })
        val outbound: Map<String, Any> = when (scheme) {
            "vless" -> linkedMapOf(
                "tag" to "proxy", "protocol" to "vless",
                "settings" to linkedMapOf("vnext" to listOf(linkedMapOf(
                    "address" to host, "port" to port,
                    "users" to listOf(linkedMapOf("id" to user, "encryption" to "none", "flow" to flow)),
                ))),
                "streamSettings" to stream,
            )
            "trojan" -> linkedMapOf(
                "tag" to "proxy", "protocol" to "trojan",
                "settings" to linkedMapOf("servers" to listOf(linkedMapOf("address" to host, "port" to port, "password" to password))),
                "streamSettings" to stream,
            )
            "vmess" -> linkedMapOf(
                "tag" to "proxy", "protocol" to "vmess",
                "settings" to linkedMapOf("vnext" to listOf(linkedMapOf(
                    "address" to host, "port" to port,
                    "users" to listOf(linkedMapOf("id" to user, "alterId" to 0, "security" to method)),
                ))),
                "streamSettings" to stream,
            )
            "ss" -> linkedMapOf(
                "tag" to "proxy", "protocol" to "shadowsocks",
                "settings" to linkedMapOf("servers" to listOf(linkedMapOf("address" to host, "port" to port, "method" to method, "password" to password))),
            )
            else -> error("پروتکل اشتراک پشتیبانی نمی‌شود")
        }
        val root = linkedMapOf<String, Any>(
            "log" to mapOf("loglevel" to "warning"),
            "inbounds" to listOf(
                mapOf("tag" to "socks-in", "listen" to "127.0.0.1", "port" to localPort + 1, "protocol" to "socks", "settings" to mapOf("auth" to "noauth", "udp" to true)),
                mapOf("tag" to "http-in", "listen" to "127.0.0.1", "port" to localPort, "protocol" to "http", "settings" to emptyMap<String, Any>()),
            ),
            "outbounds" to listOf(outbound, mapOf("tag" to "direct", "protocol" to "freedom")),
            "routing" to mapOf("domainStrategy" to "AsIs"),
        )
        return jsonEncode(root)
    }

    private fun jsonEncode(value: Any?): String = when (value) {
        null -> "null"
        is String -> "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\""
        is Number, is Boolean -> value.toString()
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { jsonEncode(it.key.toString()) + ":" + jsonEncode(it.value) }
        is Iterable<*> -> value.joinToString(",", "[", "]") { jsonEncode(it) }
        else -> jsonEncode(value.toString())
    }

    fun ping(node: DesktopNode): Long {
        if (node.host.isBlank() || node.port !in 1..65535) return -1
        return runCatching {
            val started = System.nanoTime()
            Socket().use { it.connect(InetSocketAddress(node.host, node.port), 1_200) }
            (System.nanoTime() - started) / 1_000_000
        }.getOrDefault(-1)
    }
}

