package app.novax.client

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import app.novax.client.core.VpnState
import app.novax.client.data.Store
import app.novax.client.ui.NovaApp
import app.novax.client.ui.NovaTheme
import app.novax.client.vpn.NovaVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

class MainActivity : ComponentActivity() {

    private val vpnLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) NovaVpnService.start(this)
        else Toast.makeText(this, R.string.vpn_denied, Toast.LENGTH_SHORT).show()
    }
    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        handleIntent(intent)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)

        Store.restartVpn = {
            NovaVpnService.stop(this)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (Store.selectedProfile() != null && VpnService.prepare(this) == null) NovaVpnService.start(this)
            }, 900)
        }
        setContent { NovaTheme { NovaApp(onToggle = ::toggle) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** Reads a shared/opened file (max 2 MB) as text; null if it is unreadable or too large. */
    private fun readUri(uri: Uri): String? = runCatching {
        contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > 2_000_000) return@use null
                out.write(buf, 0, n)
            }
            String(out.toByteArray(), Charsets.UTF_8).removePrefix("\uFEFF")
        }
    }.getOrNull()

    /** Handles links, "Open with" files and shared text/files. */
    private fun handleIntent(i: Intent?) {
        if (i == null) return
        val texts = mutableListOf<String>()
        var subscriptionUrl: String? = null
        when (i.action) {
            Intent.ACTION_VIEW -> {
                val uri = i.data ?: return
                when (uri.scheme?.lowercase()) {
                    "content", "file" -> readUri(uri)?.let { texts += it }
                    // clash://install-config?url=... and sing-box://import-remote-profile?url=...
                    "clash", "sing-box" -> subscriptionUrl = uri.getQueryParameter("url")
                    else -> texts += uri.toString()
                }
            }
            Intent.ACTION_SEND -> {
                i.getStringExtra(Intent.EXTRA_TEXT)?.let { texts += it }
                @Suppress("DEPRECATION")
                val stream: Uri? = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else i.getParcelableExtra(Intent.EXTRA_STREAM)
                stream?.let { readUri(it) }?.let { texts += it }
            }
            else -> return
        }
        // Handled once: a rotation re-delivers the same intent.
        i.action = null
        i.data = null

        val url = subscriptionUrl
        if (!url.isNullOrBlank() && url.startsWith("http", true)) {
            val sub = Store.addSub("", url)
            Toast.makeText(this, R.string.add_subscription, Toast.LENGTH_SHORT).show()
            MainScope().launch(Dispatchers.IO) { runCatching { Store.refreshSub(sub) } }
            return
        }
        val n = if (texts.isEmpty()) 0 else Store.importText(texts.joinToString("\n"))
        Toast.makeText(this, if (n > 0) getString(R.string.imported_n, n) else getString(R.string.nothing_imported), Toast.LENGTH_SHORT).show()
    }

    private fun toggle() {
        when (Store.vpn.value) {
            is VpnState.Connected, is VpnState.Connecting -> NovaVpnService.stop(this)
            else -> {
                if (Store.selectedProfile() == null) {
                    Toast.makeText(this, R.string.no_server, Toast.LENGTH_SHORT).show(); return
                }
                val prep = VpnService.prepare(this)
                if (prep != null) vpnLauncher.launch(prep) else NovaVpnService.start(this)
            }
        }
    }
}
