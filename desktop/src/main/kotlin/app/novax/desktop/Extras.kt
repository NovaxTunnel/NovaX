package app.novax.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.Proxy
import java.net.URL

/** Total bytes received/sent by the machine (from `netstat -e`), used for the speed and totals on the home screen. */
internal object NetStats {
    /** tun=true: bytes of the NovaX TUN adapter (exactly the tunnelled traffic). Otherwise: total of the machine's interfaces. */
    fun read(tun: Boolean = false): Pair<Long, Long>? = runCatching {
        if (tun) {
            val cmd = "\$s = Get-NetAdapterStatistics -Name 'NovaX-TUN' -ErrorAction Stop; Write-Output (\"\" + \$s.ReceivedBytes + ' ' + \$s.SentBytes)"
            val p = ProcessBuilder("powershell.exe", "-NoProfile", "-Command", cmd).redirectErrorStream(true).start()
            val t = p.inputStream.bufferedReader().readText().trim(); p.waitFor()
            val parts = t.split(Regex("\\s+"))
            if (parts.size == 2) parts[0].toLong() to parts[1].toLong() else null
        } else {
            val p = ProcessBuilder("netstat", "-e").redirectErrorStream(true).start()
            val text = p.inputStream.bufferedReader().readText(); p.waitFor()
            val m = text.lineSequence().mapNotNull { Regex("(\\d{4,})\\s+(\\d{4,})").find(it) }.firstOrNull()
            m?.let { it.groupValues[1].toLong() to it.groupValues[2].toLong() }
        }
    }.getOrNull()
}

internal fun fmtDur(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
}

internal fun fmtBytes(n: Long): String = when {
    n < 1024 -> "$n B"
    n < 1024 * 1024 -> "%.1f KB".format(n / 1024.0)
    n < 1024L * 1024 * 1024 -> "%.1f MB".format(n / 1048576.0)
    else -> "%.2f GB".format(n / 1073741824.0)
}

/** Windows has no flag emoji, so real flag images are fetched (through the tunnel) once and cached on disk. */
@Composable
internal fun FlagImage(code: String, proxy: Proxy?, modifier: Modifier = Modifier) {
    val bmp by produceState<ImageBitmap?>(null, code) { value = withContext(Dispatchers.IO) { loadFlag(code, proxy) } }
    val b = bmp
    if (b != null) Image(b, code, modifier.clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
    else Box(modifier.clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.10f)))
}

private fun loadFlag(code: String, proxy: Proxy?): ImageBitmap? {
    val c = code.lowercase()
    if (!Regex("[a-z]{2}").matches(c)) return null
    val f = File(System.getProperty("user.home"), ".novax/flags/$c.png")
    if (!f.isFile) {
        for (u in listOf("https://flagcdn.com/w160/$c.png", "https://flagsapi.com/${c.uppercase()}/flat/64.png")) {
            val ok = runCatching {
                f.parentFile.mkdirs()
                val con = (if (proxy != null) URL(u).openConnection(proxy) else URL(u).openConnection()) as java.net.HttpURLConnection
                con.connectTimeout = 5000; con.readTimeout = 8000
                f.writeBytes(con.inputStream.use { it.readBytes() })
            }.isSuccess
            if (ok && f.length() > 100) break else f.delete()
        }
    }
    return runCatching { org.jetbrains.skia.Image.makeFromEncoded(f.readBytes()).toComposeImageBitmap() }.getOrNull()
}

/** Android-style glass card. */
@Composable
internal fun GlassBox(accent: Color? = null, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    val tint = accent ?: Color.White
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(tint.copy(alpha = if (accent != null) 0.12f else 0.07f))
            .border(if (accent != null) 1.5.dp else 1.dp, tint.copy(alpha = if (accent != null) 0.55f else 0.12f), shape)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(16.dp),
        content = content,
    )
}
