package app.novax.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.delay
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import org.yaml.snakeyaml.Yaml
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import java.util.Base64
import java.net.InetSocketAddress
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import org.json.JSONObject
import app.novax.client.core.fmtBytes
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
private val desktopPrefsFile get() = File(System.getProperty("user.home"), ".novax/desktop.properties")
private fun loadDesktopFlag(key: String, default: Boolean): Boolean = runCatching {
    val p = java.util.Properties()
    desktopPrefsFile.inputStream().use(p::load)
    p.getProperty(key)?.toBooleanStrictOrNull() ?: default
}.getOrDefault(default)
private fun saveDesktopFlag(key: String, value: Boolean) { runCatching {
    val p = java.util.Properties()
    if (desktopPrefsFile.isFile) desktopPrefsFile.inputStream().use(p::load)
    p.setProperty(key, value.toString())
    desktopPrefsFile.parentFile.mkdirs()
    desktopPrefsFile.outputStream().use { p.store(it, "NovaX desktop settings") }
} }
private fun loadTheme(): Int = runCatching { themeFile.readText().trim().toInt() }.getOrDefault(0).coerceIn(0, PALETTES.lastIndex)
private fun saveTheme(i: Int) { runCatching { themeFile.parentFile.mkdirs(); themeFile.writeText(i.toString()) } }

private enum class Engine(val label: String) {
    XRAY("Xray"), CLASH("Mihomo"), SINGBOX("sing-box"),
    /** WireGuard runs on the Xray core (its built-in WireGuard outbound). */
    WIREGUARD("WireGuard"),
}

/** A path passed on the command line (Windows "Open with" / drag onto the exe) is opened on start. */
fun main(args: Array<String>) = application {
    Window(onCloseRequest = ::exitApplication, title = "NovaX") { DesktopUi(args.firstOrNull()) }
}

@Composable
private fun DesktopUi(initialFile: String?) {
    var engine by remember { mutableStateOf(Engine.CLASH) }
    var config by remember { mutableStateOf<File?>(null) }
    var status by remember { mutableStateOf("یک فایل کانفیگ انتخاب کنید.") }
    var running by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf(false) }
    var connectedSince by remember { mutableStateOf<Long?>(null) }
    var trafficTotal by remember { mutableStateOf(0L to 0L) }
    var trafficSpeed by remember { mutableStateOf(0L to 0L) }
    var clockNow by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var tun by remember { mutableStateOf(false) }
    var systemProxy by remember { mutableStateOf(false) }
    var autoReconnect by remember { mutableStateOf(loadDesktopFlag("autoReconnect", true)) }
    var bypassIran by remember { mutableStateOf(loadDesktopFlag("bypassIran", false)) }
    var port by remember { mutableStateOf("7890") }
    var pingBusy by remember { mutableStateOf(false) }
    var pingStatus by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val runner = remember { CoreRunner() }
    LaunchedEffect(running) {
        if (!running) { trafficTotal = 0L to 0L; trafficSpeed = 0L to 0L }
        else {
            var previous = withContext(Dispatchers.IO) { runner.queryTrafficTotal() }
            trafficTotal = 0L to 0L
            while (running) {
                delay(1000)
                val current = withContext(Dispatchers.IO) { runner.queryTrafficTotal() }
                val up = (current.first - previous.first).coerceAtLeast(0L)
                val down = (current.second - previous.second).coerceAtLeast(0L)
                trafficSpeed = up to down
                trafficTotal = (trafficTotal.first + up) to (trafficTotal.second + down)
                previous = current
            }
        }
    }
    LaunchedEffect(Unit) { while (true) { clockNow = System.currentTimeMillis(); delay(1000) } }

    fun openConfig(candidate: File) {
        try {
            // The file decides the engine: .conf -> WireGuard, sing-box JSON vs Xray JSON, .yaml -> Mihomo.
            val target = detectEngine(candidate) ?: engine
            validate(candidate, target)
            engine = target
            if (target == Engine.XRAY || target == Engine.WIREGUARD) tun = false
            config = candidate
            pingStatus = ""
            status = "فایل معتبر: ${candidate.name} (${target.label})"
        } catch (e: Exception) { status = "خطا: ${e.message}" }
    }
    val servers = remember { mutableStateListOf<File>().apply { addAll(loadServers()) } }
    val pings = remember { mutableStateMapOf<String, Long>() }
    val links = remember { mutableStateListOf<Pair<String, app.novax.client.core.Profile>>().apply { addAll(LinkStore.load()) } }
    val subs = remember { mutableStateListOf<LinkStore.Sub>().apply { addAll(LinkStore.subs()) } }
    var selLink by remember { mutableStateOf<String?>(null) }
    var showMore by remember { mutableStateOf(60) }
    fun reloadLinks() { links.clear(); links.addAll(LinkStore.load()); subs.clear(); subs.addAll(LinkStore.subs()) }
    fun connect() {
        if (connecting || running) return
        val cfg = config ?: run { status = "کانفیگی انتخاب نشده"; return }
        connecting = true
        status = "در حال اتصال…"
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    runner.start(engine, cfg, tun, port.toIntOrNull()?.takeIf { it in 1..65535 } ?: error("پورت نامعتبر است"), bypassIran)
                    if (systemProxy) runner.enableSystemProxy(port.toIntOrNull() ?: error("پورت نامعتبر است"))
                }
                running = true
                connectedSince = System.currentTimeMillis()
                status = "متصل شد"
            } catch (e: Exception) {
                withContext(Dispatchers.IO) { runner.stop() }
                running = false
                connectedSince = null
                status = "اجرا ناموفق: ${e.message}"
            } finally { connecting = false }
        }
    }
    fun disconnect() {
        if (connecting) return
        connecting = true
        scope.launch {
            withContext(Dispatchers.IO) { runner.stop() }
            running = false
            connectedSince = null
            connecting = false
            status = "قطع شد"
        }
    }
    fun addServer(f: File) { if (servers.none { it.absolutePath == f.absolutePath }) { servers.add(f); saveServers(servers) } }
    /** Switching config while connected reconnects only after the previous core has fully stopped. */
    fun selectServer(f: File) {
        scope.launch {
            val was = running
            connecting = true
            try {
                if (was) withContext(Dispatchers.IO) { runner.stop() }
                running = false
                openConfig(f)
                if (config?.absolutePath == f.absolutePath) addServer(f)
                if (was && config?.absolutePath == f.absolutePath) {
                    val cfg = config ?: error("کانفیگی انتخاب نشده")
                    withContext(Dispatchers.IO) {
                        runner.start(engine, cfg, tun, port.toIntOrNull()?.takeIf { it in 1..65535 } ?: error("پورت نامعتبر است"), bypassIran)
                        if (systemProxy) runner.enableSystemProxy(port.toIntOrNull() ?: error("پورت نامعتبر است"))
                    }
                    running = true
                    connectedSince = System.currentTimeMillis()
                    status = "متصل شد"
                }
            } catch (e: Exception) {
                withContext(Dispatchers.IO) { runner.stop() }
                running = false
                connectedSince = null
                status = "تعویض سرور ناموفق: ${e.message}"
            } finally { connecting = false }
        }
    }
    fun selectProfile(p: app.novax.client.core.Profile) {
        try {
            val f = if (tun) File(System.getProperty("user.home"), ".novax/run-profile-singbox.json").also { it.parentFile.mkdirs(); it.writeText(SingBoxLink.build(p)) }
                    else LinkStore.runnableFile(p, port.toIntOrNull() ?: 7890)
            selLink = p.link
            selectServer(f)
        } catch (e: Exception) { status = "خطا: ${e.message}" }
    }
    LaunchedEffect(initialFile) {
        if (initialFile != null && !running) File(initialFile).takeIf { it.isFile }?.let { openConfig(it); if (config != null) addServer(it) }
    }
    LaunchedEffect(running, autoReconnect) {
        if (running) {
            while (running) {
                delay(1000)
                if (!runner.isAlive()) {
                    if (!autoReconnect) {
                        running = false
                        status = "اتصال هسته قطع شد."
                        break
                    }
                    val cfg = config ?: break
                    connecting = true
                    status = "اتصال قطع شد؛ تلاش برای اتصال مجدد…"
                    try {
                        delay(1200)
                        withContext(Dispatchers.IO) {
                            runner.start(engine, cfg, tun, port.toIntOrNull()?.takeIf { it in 1..65535 } ?: 7890, bypassIran)
                            if (systemProxy) runner.enableSystemProxy(port.toIntOrNull() ?: 7890)
                        }
                        connectedSince = System.currentTimeMillis()
                        status = "اتصال مجدد برقرار شد"
                    } catch (e: Exception) {
                        running = false
                        status = "اتصال مجدد ناموفق: ${e.message}"
                        break
                    } finally { connecting = false }
                }
            }
        }
    }

    var themeIdx by remember { mutableStateOf(loadTheme()) }
    var tab by remember { mutableStateOf(0) }
    val pal = PALETTES[themeIdx]
    MaterialTheme(colorScheme = darkColorScheme(
        primary = pal.primary, secondary = pal.secondary, background = pal.bg, surface = pal.surface,
        surfaceVariant = pal.surface, onSurface = Color(0xFFF1F5FF), onBackground = Color(0xFFF1F5FF),
    )) {
      Surface(Modifier.fillMaxSize(), color = pal.bg) {
       Box(Modifier.fillMaxSize().drawBehind {
           drawRect(Brush.radialGradient(listOf(pal.primary.copy(alpha = 0.30f), Color.Transparent), Offset(size.width * 0.1f, size.height * 0.02f), size.width))
           drawRect(Brush.radialGradient(listOf(pal.secondary.copy(alpha = 0.16f), Color.Transparent), Offset(size.width * 0.95f, size.height * 0.55f), size.width * 0.9f))
       }) {
        Column(Modifier.fillMaxSize()) {
         Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (tab == 0) {
                var ip by remember { mutableStateOf<Pair<String, String>?>(null) }
                var realIp by remember { mutableStateOf<String?>(null) }
                var upd0 by remember { mutableStateOf<Update.Info?>(null) }
                LaunchedEffect(running) {
                    ip = null
                    if (!running) realIp = null
                    var result: Pair<String, String>? = null
                    repeat(5) { attempt ->
                        delay(if (attempt == 0) { if (running) 2500 else 0 } else 1800)
                        result = withContext(Dispatchers.IO) {
                            IpLookup.query(if (running) (port.toIntOrNull() ?: 7890) else null)
                        }
                        if (result != null) return@LaunchedEffect
                    }
                    ip = result
                    if (!running && result != null) realIp = result!!.first
                }
                LaunchedEffect(Unit) { upd0 = withContext(Dispatchers.IO) { Update.latest() } }
                Text("NovaX", style = MaterialTheme.typography.headlineMedium, color = pal.primary, modifier = Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally))
                Spacer(Modifier.height(8.dp))
                DesktopConnectButton(
                    running = running,
                    connecting = connecting,
                    enabled = config != null && !connecting,
                    primary = pal.primary,
                    secondary = pal.secondary,
                    onClick = { if (running) disconnect() else connect() },
                )
                Text(if (running) "متصل" else if (connecting) "در حال اتصال…" else status,
                    color = if (running) Color(0xFF34D399) else if (connecting) Color(0xFFFBBF24) else Color(0xFF8B93AD),
                    modifier = Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally))
                if (running) {
                    val elapsed = ((clockNow - (connectedSince ?: clockNow)).coerceAtLeast(0L) / 1000L)
                    val hours = elapsed / 3600
                    val minutes = (elapsed % 3600) / 60
                    val seconds = elapsed % 60
                    Text("%02d:%02d:%02d".format(hours, minutes, seconds), color = Color(0xFF8B93AD))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        GlassCard(modifier = Modifier.weight(1f)) { Text("دانلود", color = Color(0xFF22D3EE)); Text(fmtBytes(trafficTotal.second)); Text("↓ ${fmtBytes(trafficSpeed.second)}/s", color = Color(0xFF22D3EE)) }
                        GlassCard(modifier = Modifier.weight(1f)) { Text("آپلود", color = Color(0xFF7C5CFF)); Text(fmtBytes(trafficTotal.first)); Text("↑ ${fmtBytes(trafficSpeed.first)}/s", color = Color(0xFF7C5CFF)) }
                    }
                    Text("مجموع ترافیک نشست: ${fmtBytes(trafficTotal.first + trafficTotal.second)}", color = Color(0xFF8B93AD), style = MaterialTheme.typography.bodySmall)
                    if (engine == Engine.XRAY || engine == Engine.WIREGUARD) Text("آمار ترافیک این هسته در نسخه ویندوز از API آن در دسترس نیست.", color = Color(0xFFFBBF24), style = MaterialTheme.typography.bodySmall)
                }
                val c = ip
                val (col, label) = when {
                    c == null -> Color.White to "مشخص نشد"
                    !running -> Color.White to "قبل از اتصال"
                    realIp != null && c.first == realIp -> Color(0xFFFBBF24) to "مخفی نشده"
                    c.second.equals("IR", true) -> Color(0xFFFB7185) to "خروجی ایران؛ بد"
                    else -> Color(0xFF34D399) to "عالی؛ مخفی شد"
                }
                GlassCard {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).clip(CircleShape).background(col))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) { Text("IP شما", style = MaterialTheme.typography.bodySmall); Text(c?.first ?: "—") }
                        Text(label, color = col)
                    }
                }
                GlassCard(onClick = { tab = 1 }) {
                    Text("سرور انتخاب‌شده", style = MaterialTheme.typography.bodySmall)
                    Text(config?.name ?: "هنوز کانفیگی انتخاب نشده؛ برای افزودن لمس کن")
                }
                upd0?.let { u -> GlassCard(onClick = { runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(u.url)) } }) {
                    Text("نسخهٔ جدید " + u.tag + " آماده است؛ برای دانلود لمس کن", color = pal.secondary)
                } }
            }
            if (tab == 1) {
                Text("سرورها", style = MaterialTheme.typography.headlineSmall)
                Button(enabled = true, onClick = {
                    val dialog = FileDialog(null as Frame?, "انتخاب کانفیگ", FileDialog.LOAD)
                    dialog.isVisible = true
                    if (dialog.file != null) selectServer(File(dialog.directory, dialog.file))
                }) { Text("وارد کردن کانفیگ") }
                var subUrl by remember { mutableStateOf("") }
                var subBusy by remember { mutableStateOf(false) }
                GlassCard {
                    Text("افزودن اشتراک یا لینک", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(subUrl, { subUrl = it }, label = { Text("لینک اشتراک (https://…) یا لینک vless/vmess/trojan/ss") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !subBusy && subUrl.isNotBlank(), onClick = {
                            subBusy = true
                            scope.launch {
                                val t = subUrl.trim()
                                val n = withContext(Dispatchers.IO) { runCatching { if (t.startsWith("http")) LinkStore.addSubscription("", t) else LinkStore.importText(t, "") }.getOrElse { -1 } }
                                status = if (n < 0) "افزودن ناموفق بود" else "$n سرور اضافه شد"
                                if (n >= 0) subUrl = ""
                                reloadLinks(); subBusy = false
                            }
                        }) { Text(if (subBusy) "در حال دریافت…" else "افزودن") }
                        OutlinedButton(enabled = !subBusy, onClick = {
                            subBusy = true
                            scope.launch { withContext(Dispatchers.IO) { LinkStore.refreshAll() }; reloadLinks(); subBusy = false; status = "اشتراک‌ها به‌روز شد" }
                        }) { Text("به‌روزرسانی اشتراک‌ها") }
                    }
                }
                val groups = links.groupBy { it.first }
                groups.forEach { (g, items) ->
                    val title = when (g) { "" -> "کانفیگ‌های دستی"; "free" -> "کانفیگ رایگان"; else -> subs.firstOrNull { it.url == g }?.name ?: g }
                    Text("$title (${items.size})", style = MaterialTheme.typography.titleSmall)
                    items.take(showMore).forEach { (_, p) ->
                        val sel = selLink == p.link
                        GlassCard(selected = sel, onClick = { selectProfile(p) }) {
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f)) { Text(p.name, maxLines = 2); Text(p.type + " • " + p.address, style = MaterialTheme.typography.bodySmall, maxLines = 1) }
                                if (sel) Text("✓", color = Color(0xFF34D399))
                                pings[p.link]?.let { Text(if (it < 0) "×" else "$it ms", color = if (it in 0..300) Color(0xFF34D399) else Color(0xFFFBBF24)) }
                                TextButton(onClick = { scope.launch { pings[p.link] = withContext(Dispatchers.IO) { runCatching {
                                    val t0 = System.nanoTime(); Socket().use { it.connect(InetSocketAddress(p.address, p.port), 3000) }; (System.nanoTime() - t0) / 1_000_000 }.getOrDefault(-1L) } } }) { Text("پینگ") }
                                TextButton(onClick = { LinkStore.remove(g, p.link); reloadLinks() }) { Text("حذف", color = Color(0xFFFB7185)) }
                            }
                        }
                    }
                    if (items.size > showMore) OutlinedButton(onClick = { showMore += 60 }) { Text("نمایش بیشتر (${items.size - showMore})") }
                }
                if (servers.isEmpty() && links.isEmpty()) Text("هنوز سروری نیست؛ فایل کانفیگ (Xray/Mihomo/sing-box/WireGuard) اضافه کن.", style = MaterialTheme.typography.bodySmall)
                servers.toList().forEach { f ->
                    val sel = config?.absolutePath == f.absolutePath
                    val eng = detectEngine(f)
                    GlassCard(selected = sel, onClick = { selectServer(f) }) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(f.name, maxLines = 2)
                                Text(eng?.label ?: "نامشخص", style = MaterialTheme.typography.bodySmall)
                            }
                            if (sel) Text("✓", color = Color(0xFF34D399))
                            pings[f.absolutePath]?.let { Text(if (it < 0) "×" else "$it ms", color = if (it in 0..300) Color(0xFF34D399) else Color(0xFFFBBF24)) }
                            TextButton(onClick = {
                                scope.launch {
                                    pings[f.absolutePath] = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val e = extractEndpoint(f, eng ?: Engine.CLASH)
                                            val t0 = System.nanoTime()
                                            Socket().use { it.connect(InetSocketAddress(e.first, e.second), 3000) }
                                            (System.nanoTime() - t0) / 1_000_000
                                        }.getOrDefault(-1L)
                                    }
                                }
                            }) { Text("پینگ") }
                            TextButton(onClick = { servers.remove(f); saveServers(servers) }) { Text("حذف", color = Color(0xFFFB7185)) }
                        }
                    }
                }
            }
            if (tab == 2) {
            var warpIdx by remember { mutableStateOf(0) }
            var warpEndpoints by remember { mutableStateOf(listOf("162.159.192.1:2408")) }
            var subsList by remember { mutableStateOf(FreeConfigBatch.freeSubs) }
            LaunchedEffect(Unit) {
                withContext(Dispatchers.IO) { FreeConfigBatch.warpEndpointsNow() to FreeConfigBatch.subsNow() }
                    .let { (w, s) -> warpEndpoints = w; subsList = s }
            }
            var freeBusy by remember { mutableStateOf(false) }
            var freeKeepOnCancel by remember { mutableStateOf(false) }
            var freeCanceling by remember { mutableStateOf(false) }
            var freeProgress by remember { mutableStateOf("") }
            val freeStaged = remember { mutableStateListOf<String>() }
            var freeJob by remember { mutableStateOf<Job?>(null) }

            Text("دریافت کانفیگ رایگان", style = MaterialTheme.typography.titleMedium)
            Text("کانفیگ‌ها ابتدا در یک نوبت موقت جمع‌آوری و با TCP آزمایش می‌شوند؛ فقط پس از پایان یا انتخاب دکمهٔ سبز به کتابخانه اضافه خواهند شد.", style = MaterialTheme.typography.bodySmall)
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
                            withContext(Dispatchers.Main) { LinkStore.importText(freeStaged.joinToString("\n"), "free"); reloadLinks() }
                            freeProgress = "پایان دریافت؛ " + saved + " کانفیگ جدید به کتابخانه اضافه شد."
                            status = "فهرست کانفیگ‌های رایگان: " + FreeConfigBatch.libraryPath()
                            freeStaged.clear()
                        } catch (cancelled: CancellationException) {
                            val keep = freeKeepOnCancel
                            val saved = if (keep) withContext(NonCancellable) { FreeConfigBatch.saveToLibrary(freeStaged.toList()) } else 0
                            if (!keep) freeStaged.clear()
                            freeProgress = if (keep) "متوقف شد؛ " + saved + " کانفیگ سالمِ این نوبت اضافه شد." else "این نوبت لغو شد؛ کانفیگ‌های موقت حذف شدند."
                            if (keep && saved > 0) status = "فهرست کانفیگ‌های رایگان: " + FreeConfigBatch.libraryPath()
                        } catch (e: Exception) {
                            freeProgress = "خطا در دریافت: " + (e.message ?: "خطای نامشخص")
                            freeStaged.clear()
                        } finally {
                            freeBusy = false
                            freeJob = null
                            freeKeepOnCancel = false
                            freeCanceling = false
                        }
                    }
                }) { Text(if (freeBusy) "در حال دریافت…" else "دریافت و آزمایش رایگان") }
                Button(
                    enabled = freeBusy && !freeCanceling,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = { freeCanceling = true; freeKeepOnCancel = false; freeProgress = "در حال لغو و حذف نوبت فعلی…"; freeJob?.cancel() }
                ) { Text(if (freeCanceling) "در حال لغو…" else "لغو و حذف این نوبت") }
                Button(
                    enabled = freeBusy && !freeCanceling,
                    colors = ButtonDefaults.buttonColors(containerColor = androidx.compose.ui.graphics.Color(0xFF2E7D32)),
                    onClick = { freeCanceling = true; freeKeepOnCancel = true; freeProgress = "در حال لغو؛ کانفیگ‌های سالم فعلی در حال افزودن…"; freeJob?.cancel() }
                ) { Text(if (freeCanceling) "در حال لغو…" else "لغو و افزودن (" + freeStaged.size + ")") }
            }
            if (freeProgress.isNotBlank() || freeBusy) {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text(freeProgress.ifBlank { "در حال آماده‌سازی دریافت…" }, style = MaterialTheme.typography.bodyMedium)
                        if (freeBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text("کانفیگ سالم در نوبت فعلی", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Text(freeStaged.size.toString(), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                        }
                        if (freeBusy) Text("نتایج موقت‌اند؛ دکمهٔ قرمز همهٔ این نوبت را دور می‌ریزد و دکمهٔ سبز فقط موارد سالم فعلی را اضافه می‌کند.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Text("اشتراک‌های رایگان آماده", style = MaterialTheme.typography.titleMedium)
            subsList.forEach { (name, url) ->
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(name, Modifier.weight(1f))
                    OutlinedButton(enabled = !freeBusy, onClick = {
                        scope.launch {
                            freeProgress = "در حال دریافت «" + name + "»…"
                            val n = withContext(Dispatchers.IO) { runCatching { LinkStore.addSubscription(name, url) }.getOrElse { -1 } }
                            freeProgress = if (n < 0) "دریافت ناموفق بود" else "$n سرور از «" + name + "» اضافه شد؛ در تب سرورها ببین"
                            withContext(Dispatchers.Main) { reloadLinks() }
                        }
                    }) { Text("افزودن") }
                }
            }
            }
            if (tab == 3) {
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
                                Socket().use { it.connect(InetSocketAddress(endpoint.first, endpoint.second), 3000) }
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
                OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, modifier = Modifier.width(110.dp), singleLine = true)
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = systemProxy, onCheckedChange = { systemProxy = it }, enabled = !running && !connecting)
                Text("استفاده از پراکسی سیستم Windows")
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = autoReconnect, onCheckedChange = {
                    autoReconnect = it
                    saveDesktopFlag("autoReconnect", it)
                })
                Text("اتصال مجدد خودکار پس از توقف ناخواسته هسته")
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = bypassIran, onCheckedChange = {
                    bypassIran = it
                    saveDesktopFlag("bypassIran", it)
                    status = if (running) "برای اعمال عبور مستقیم ایران، اتصال را یک‌بار قطع و وصل کنید." else "عبور مستقیم ایران ذخیره شد."
                }, enabled = !running && !connecting)
                Text("عبور مستقیم ایران (در هسته‌های پشتیبانی‌شده)")
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = tun, onCheckedChange = { v -> tun = v; links.firstOrNull { it.second.link == selLink }?.let { selectProfile(it.second) } }, enabled = !connecting && engine in setOf(Engine.CLASH, Engine.SINGBOX))
                Text("حالت TUN: کل ترافیک کامپیوتر از VPN رد می‌شود (Mihomo و sing-box؛ نیاز به Run as administrator)")
            }
            Text("برای TUN باید برنامه را با Run as administrator اجرا کنید. در حالت TUN، مسیر TUN در کانفیگ کاری Mihomo یا sing-box فعال می‌شود. WireGuard با Xray اجرا می‌شود و فقط پراکسی محلی HTTP (پورت بالا) و SOCKS (پورت بعدی) می‌سازد.", style = MaterialTheme.typography.bodySmall)
            }
            if (tab == 3) {
                var upd by remember { mutableStateOf<Update.Info?>(null) }
                LaunchedEffect(Unit) { upd = withContext(Dispatchers.IO) { Update.latest() } }
                Text("نسخهٔ فعلی: " + Update.currentVersion, style = MaterialTheme.typography.bodySmall)
                upd?.let { u ->
                    Button(onClick = { runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(u.url)) } }) { Text("نسخهٔ جدید " + u.tag + " آماده است — دانلود") }
                }
                Text("رنگ برنامه", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    PALETTES.forEachIndexed { i, p ->
                        Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally, modifier = Modifier.clickable { themeIdx = i; saveTheme(i) }) {
                            Box(Modifier.size(48.dp).clip(CircleShape)
                                .background(Brush.linearGradient(listOf(p.primary, p.secondary)))
                                .border(if (themeIdx == i) 3.dp else 1.dp, if (themeIdx == i) Color.White else Color.Gray, CircleShape))
                            Text(p.name, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
         }
         BottomBar(tab, pal) { tab = it }
        }
       }
      }
    }
}

@Composable
private fun GlassCard(selected: Boolean = false, onClick: (() -> Unit)? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val green = Color(0xFF34D399)
    Column(
        modifier.fillMaxWidth().clip(shape)
            .background(if (selected) green.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f))
            .border(if (selected) 2.dp else 1.dp, if (selected) green else Color.White.copy(alpha = 0.10f), shape)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(14.dp),
        content = content,
    )
}

@Composable
private fun DesktopConnectButton(
    running: Boolean,
    connecting: Boolean,
    enabled: Boolean,
    primary: Color,
    secondary: Color,
    onClick: () -> Unit,
) {
    val active = running || connecting
    val inf = rememberInfiniteTransition(label = "desktop-connect-pulse")
    val pulse by inf.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "desktop-connect-p",
    )
    val color by animateColorAsState(
        if (running) Color(0xFF34D399) else if (connecting) Color(0xFFFBBF24) else primary,
        label = "desktop-connect-color",
    )
    val gradient = when {
        running -> listOf(Color(0xFF22C55E), Color(0xFF34D399))
        connecting -> listOf(Color(0xFFFBBF24), Color(0xFFFB7185))
        else -> listOf(primary, secondary)
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
        if (active) repeat(3) { i ->
            val p = (pulse + i / 3f) % 1f
            Box(Modifier.size((170 + 100 * p).dp).border(2.dp, color.copy(alpha = (1f - p) * 0.5f), CircleShape))
        }
        Box(Modifier.size(210.dp).clip(CircleShape)
            .background(Brush.radialGradient(listOf(color.copy(alpha = 0.35f), Color.Transparent))))
        Box(
            Modifier.size(150.dp).shadow(28.dp, CircleShape, ambientColor = color, spotColor = color)
                .clip(CircleShape).background(Brush.linearGradient(gradient))
                .clickable(enabled = enabled) { onClick() },
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) {
            Text(if (connecting) "…" else "⏻", color = Color.White,
                style = MaterialTheme.typography.headlineLarge)
        }
    }
}

@Composable
private fun BottomBar(tab: Int, pal: DesktopPalette, onTab: (Int) -> Unit) {
    val items = listOf("خانه" to "⌂", "سرورها" to "▤", "رایگان" to "✧", "تنظیمات" to "⚙")
    val shape = RoundedCornerShape(28.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)
            .clip(shape).background(Color.White.copy(alpha = 0.07f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape).padding(6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        items.forEachIndexed { i, (name, glyph) ->
            val selected = tab == i
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(22.dp))
                    .then(if (selected) Modifier.background(Brush.linearGradient(listOf(pal.primary, pal.secondary))) else Modifier)
                    .clickable { onTab(i) }.padding(vertical = 11.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text(glyph, color = if (selected) Color.White else Color(0xFF8B93AD))
                if (selected) {
                    Spacer(Modifier.width(6.dp))
                    Text(name, color = Color.White, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private val serversFile get() = File(System.getProperty("user.home"), ".novax/servers.txt")
private fun loadServers(): List<File> = runCatching { serversFile.readLines().map { File(it) }.filter { it.isFile } }.getOrDefault(emptyList())
private fun saveServers(list: List<File>) { runCatching { serversFile.parentFile.mkdirs(); serversFile.writeText(list.joinToString("\n") { it.absolutePath }) } }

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
            (root["proxy-groups"] as? List<*>)?.isNotEmpty() == true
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
private fun toJson(v: Any?): String = when (v) {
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


private fun applyMihomoIranDirect(root: MutableMap<String, Any?>) {
    @Suppress("UNCHECKED_CAST")
    val rules = (root["rules"] as? MutableList<Any?>) ?: mutableListOf<Any?>().also { root["rules"] = it }
    val additions = listOf("DOMAIN-SUFFIX,ir,DIRECT", "GEOIP,IR,DIRECT,no-resolve")
    val existing = rules.map { it.toString().trim().uppercase() }.toSet()
    val insertAt = rules.indexOfFirst { it.toString().trim().startsWith("MATCH,", true) || it.toString().trim().startsWith("FINAL,", true) }
        .let { if (it < 0) rules.size else it }
    additions.filterNot { it.uppercase() in existing }.asReversed().forEach { rules.add(insertAt, it) }
}

/** sing-box config: keep the user's file, add a local mixed inbound (and a TUN inbound when asked). */
private fun singBoxConfigText(file: File, tun: Boolean, port: Int): String {
    val root = LinkedHashMap(loadJsonMap(file.readText()))
    val existing = (root["inbounds"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
        .map { m -> m.entries.associate { it.key.toString() to it.value } }
    val kept = if (tun) existing.filter { it["type"] != "tun" } else existing
    val added = mutableListOf<Map<String, Any?>>()
    if (tun) added += linkedMapOf(
        "type" to "tun", "tag" to "novax-tun", "address" to listOf("172.19.0.1/30"),
        "auto_route" to true, "strict_route" to true, "stack" to "mixed",
    )
    if (kept.isEmpty()) added += linkedMapOf(
        "type" to "mixed", "tag" to "novax-in", "listen" to "127.0.0.1", "listen_port" to port,
    )
    root["inbounds"] = kept + added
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

private class CoreRunner {
    private var process: Process? = null
    @Volatile private var controllerPort: Int = 0
    @Volatile private var controllerSecret: String = ""
    @Volatile private var lastTraffic: Pair<Long, Long> = 0L to 0L
    private val home = File(System.getProperty("user.home"), ".novax").apply { mkdirs() }
    private val proxyBackup = File(home, "windows-proxy-backup.txt")
    private val proxyKey = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings"

    private fun freePort(): Int = ServerSocket(0, 0, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }

    private fun installBundledCore(engine: Engine): File {
        val name = when (engine) {
            Engine.XRAY, Engine.WIREGUARD -> "xray.exe"
            Engine.CLASH -> "mihomo.exe"
            Engine.SINGBOX -> "sing-box.exe"
        }
        val target = File(home, "cores/$name")
        if (target.isFile && target.length() > 0L) return target
        val stream = javaClass.classLoader.getResourceAsStream("cores/$name")
            ?: error("هسته $name داخل بسته برنامه پیدا نشد")
        target.parentFile.mkdirs()
        stream.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
        return target
    }

    /** Runs a short validation command and fails with the core's own message if it rejects the config. */
    private fun preflight(args: List<String>, dir: File, logName: String, what: String) {
        val checkLog = File(home, logName)
        val checker = ProcessBuilder(args).directory(dir)
            .redirectErrorStream(true).redirectOutput(checkLog).start()
        if (!checker.waitFor(20, TimeUnit.SECONDS)) {
            checker.destroyForcibly()
            error("اعتبارسنجی $what بیش از ۲۰ ثانیه طول کشید؛ گزارش: ${checkLog.absolutePath}")
        }
        if (checker.exitValue() != 0) {
            val detail = checkLog.takeIf { it.isFile }?.readText()?.takeLast(4000).orEmpty()
            error("هسته کانفیگ را نپذیرفت: ${detail.ifBlank { checkLog.absolutePath }}")
        }
    }

    fun isAlive(): Boolean = process?.isAlive == true

    fun start(engine: Engine, config: File, tun: Boolean, port: Int, bypassIran: Boolean = false) {
        check(process?.isAlive != true) { "یک هسته از قبل فعال است" }
        require(!tun || engine == Engine.CLASH || engine == Engine.SINGBOX) { "TUN فقط توسط Mihomo و sing-box پشتیبانی می‌شود" }
        val binary = installBundledCore(engine)
        val target = File(home, when (engine) {
            Engine.XRAY -> "config.json"
            Engine.CLASH -> "config.yaml"
            Engine.SINGBOX -> "config-singbox.json"
            Engine.WIREGUARD -> "config-wireguard.json"
        })
        controllerPort = if (engine == Engine.CLASH || engine == Engine.SINGBOX) freePort() else 0
        controllerSecret = if (controllerPort != 0) java.util.UUID.randomUUID().toString() else ""
        lastTraffic = 0L to 0L
        when (engine) {
            Engine.CLASH -> if (tun) {
                @Suppress("UNCHECKED_CAST")
                val root = Yaml().load<MutableMap<String, Any?>>(mihomoYamlText(config))
                @Suppress("UNCHECKED_CAST")
                val tunConfig = (root["tun"] as? MutableMap<String, Any?>) ?: linkedMapOf<String, Any?>().also { root["tun"] = it }
                tunConfig["enable"] = true
                tunConfig.putIfAbsent("stack", "system")
                tunConfig.putIfAbsent("auto-route", true)
                tunConfig.putIfAbsent("strict-route", true)
                if (bypassIran) applyMihomoIranDirect(root)
                root["external-controller"] = "127.0.0.1:$controllerPort"
                root["secret"] = controllerSecret
                target.writeText(Yaml().dump(root))
                check(isAdministrator()) { "حالت TUN به دسترسی مدیر (Administrator) نیاز دارد. روی NovaX راست‌کلیک کن و «Run as administrator» را بزن، یا کلید حالت TUN را خاموش کن." }
            } else {
                @Suppress("UNCHECKED_CAST")
                val root = Yaml().load<MutableMap<String, Any?>>(mihomoYamlText(config))
                if (bypassIran) applyMihomoIranDirect(root)
                root["external-controller"] = "127.0.0.1:$controllerPort"
                root["secret"] = controllerSecret
                target.writeText(Yaml().dump(root))
            }
            Engine.XRAY -> Files.copy(config.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            Engine.SINGBOX -> {
                val root = JSONObject(singBoxConfigText(config, tun, port))
                val experimental = root.optJSONObject("experimental") ?: JSONObject()
                experimental.put("clash_api", JSONObject()
                    .put("external_controller", "127.0.0.1:$controllerPort")
                    .put("secret", controllerSecret))
                root.put("experimental", experimental)
                target.writeText(root.toString(2))
                if (tun) check(isAdministrator()) { "حالت TUN به دسترسی مدیر (Administrator) نیاز دارد. روی NovaX راست‌کلیک کن و «Run as administrator» را بزن، یا کلید حالت TUN را خاموش کن." }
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
        when (engine) {
            Engine.CLASH -> preflight(listOf(binary.absolutePath, "-t", "-d", runDir.absolutePath, "-f", target.absolutePath), runDir, "mihomo-check.log", "YAML")
            Engine.SINGBOX -> preflight(listOf(binary.absolutePath, "check", "-c", target.absolutePath, "-D", singBoxData.absolutePath), home, "singbox-check.log", "JSON")
            else -> {}
        }

        process = ProcessBuilder(args).directory(runDir).redirectErrorStream(true)
            .redirectOutput(logFile).start()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        while (process?.isAlive == true && System.nanoTime() < deadline) {
            Thread.sleep(200)
        }
        check(process?.isAlive == true) {
            val detail = logFile.takeIf { it.isFile }?.readText()?.takeLast(4000).orEmpty()
            "هسته پس از شروع متوقف شد: ${detail.ifBlank { logFile.absolutePath }}"
        }
    }

    fun enableSystemProxy(port: Int) {
        require(port in 1..65535) { "پورت باید بین 1 و 65535 باشد" }
        check(process?.isAlive == true) { "ابتدا هسته را اجرا کنید" }
        if (!proxyBackup.exists()) {
            val enable = registryValue("ProxyEnable") ?: "0"
            val server = registryValue("ProxyServer") ?: ""
            val override = registryValue("ProxyOverride") ?: ""
            proxyBackup.writeText("$enable\n$server\n$override")
        }
        powershell("New-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyEnable -PropertyType DWord -Value 1 -Force | Out-Null; New-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyServer -PropertyType String -Value '127.0.0.1:$port' -Force | Out-Null; New-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyOverride -PropertyType String -Value '<local>' -Force | Out-Null;")
        powershell("Add-Type -Namespace Win32 -Name Native -MemberDefinition '[DllImport(\"wininet.dll\",SetLastError=true)] public static extern bool InternetSetOption(IntPtr h,int o,IntPtr b,int l);'; [Win32.Native]::InternetSetOption([IntPtr]::Zero,39,[IntPtr]::Zero,0) | Out-Null; [Win32.Native]::InternetSetOption([IntPtr]::Zero,37,[IntPtr]::Zero,0) | Out-Null")
    }

    fun queryTrafficTotal(): Pair<Long, Long> {
        if (controllerPort == 0 || process?.isAlive != true) return lastTraffic
        return try {
            val c = URL("http://127.0.0.1:$controllerPort/connections").openConnection() as HttpURLConnection
            c.setRequestProperty("Authorization", "Bearer $controllerSecret")
            c.connectTimeout = 900
            c.readTimeout = 1500
            val body = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            val json = JSONObject(body)
            (json.optLong("uploadTotal") to json.optLong("downloadTotal")).also { lastTraffic = it }
        } catch (_: Throwable) { lastTraffic }
    }

    fun stop() {
        process?.let { running ->
            running.destroy()
            if (!running.waitFor(3, TimeUnit.SECONDS)) running.destroyForcibly()
        }
        process = null
        controllerPort = 0
        controllerSecret = ""
        lastTraffic = 0L to 0L
        restoreSystemProxy()
    }

    private fun restoreSystemProxy() {
        if (!proxyBackup.isFile) return
        val values = proxyBackup.readLines()
        if (values.isNotEmpty()) {
            val enabled = values[0].toIntOrNull() ?: 0
            val server = values.getOrElse(1) { "" }.replace("'", "''")
            val override = values.getOrElse(2) { "" }.replace("'", "''")
            powershell("New-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyEnable -PropertyType DWord -Value $enabled -Force | Out-Null; if ('$server' -eq '') { Remove-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyServer -ErrorAction SilentlyContinue } else { New-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyServer -PropertyType String -Value '$server' -Force | Out-Null }; if ('$override' -eq '') { Remove-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyOverride -ErrorAction SilentlyContinue } else { New-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyOverride -PropertyType String -Value '$override' -Force | Out-Null }")
        }
        proxyBackup.delete()
    }

    private fun registryValue(name: String): String? {
        val p = ProcessBuilder("reg.exe", "query", proxyKey, "/v", name).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(3, TimeUnit.SECONDS)
        return out.lineSequence().firstOrNull { it.contains(name) }?.trim()?.split(Regex("\\s+"))?.lastOrNull()
    }

    private fun isAdministrator(): Boolean = try {
        val p = ProcessBuilder("powershell.exe", "-NoProfile", "-Command", "([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)").start()
        p.inputStream.bufferedReader().readText().trim().equals("True", true) && p.waitFor(5, TimeUnit.SECONDS)
    } catch (_: Exception) { false }

    private fun powershell(command: String) {
        val p = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", command).redirectErrorStream(true).start()
        val output = p.inputStream.bufferedReader().readText()
        check(p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0) { "تنظیم پراکسی Windows ناموفق بود: $output" }
    }
}
