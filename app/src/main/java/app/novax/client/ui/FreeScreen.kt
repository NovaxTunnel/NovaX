package app.novax.client.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.novax.client.data.CleanIp
import app.novax.client.data.IpResult
import app.novax.client.data.FreeConfigs
import app.novax.client.data.RemoteSources
import app.novax.client.data.Store
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun FreeScreen(onOpenServers: () -> Unit, onToggle: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val subs by Store.subs.collectAsStateWithLifecycle()
    var scanSource by remember { mutableStateOf<List<String>?>(null) }
    var busyUrl by remember { mutableStateOf<String?>(null) }
    var subList by remember { mutableStateOf(RemoteSources.subscriptions(ctx)) }
    fun toast(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_SHORT).show()
    LaunchedEffect(Unit) { if (RemoteSources.refresh(ctx)) subList = RemoteSources.subscriptions(ctx) }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("رایگان", color = TextHi, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))

        FreeMethod(Icons.Rounded.Search, "کانفیگ رایگان", "از ده‌ها لیست عمومی می‌گردد، کانفیگ‌ها را تست می‌کند و فقط سالم‌ها را نگه می‌دارد. نتیجه در بخش «سرورها» ذخیره می‌شود.", "شروع اسکن") {
            scanSource = RemoteSources.listSources(ctx)
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Rounded.Link)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("اشتراک‌های رایگان آماده", color = TextHi, fontWeight = FontWeight.SemiBold)
                    Text("با یک لمس به بخش اشتراک‌ها اضافه می‌شوند و خودکار به‌روز می‌شوند.", color = TextLo, fontSize = 12.sp)
                }
            }
            subList.forEach { (name, url) ->
                val added = subs.any { it.url == url }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, color = TextHi, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (busyUrl == url) CircularProgressIndicator(Modifier.size(20.dp), color = Cyan, strokeWidth = 2.dp)
                    else NovaChip(if (added) "اضافه شده ✓" else "افزودن", !added) {
                        if (busyUrl != null) return@NovaChip
                        scope.launch {
                            busyUrl = url
                            try {
                                val (sub, isNew) = Store.addFreeSubscription(name, url)
                                val n = Store.refreshSub(sub)
                                toast(if (n > 0) "$n سرور از «$name» دریافت شد" else "سروری پیدا نشد")
                                if (isNew && n > 0) onOpenServers()
                            } catch (_: Exception) { toast("دریافت ناموفق بود؛ اینترنت را بررسی کن") }
                            busyUrl = null
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    scanSource?.let { src -> FreeScanDialog("کانفیگ رایگان", src, onOpenServers) { scanSource = null } }
}

@Composable
private fun IconBadge(icon: ImageVector) {
    Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Accent), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun FreeMethod(icon: ImageVector, title: String, desc: String, action: String, onClick: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = TextHi, fontWeight = FontWeight.SemiBold)
                Text(desc, color = TextLo, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        NovaChip(action, true, onClick)
    }
}

@Composable
private fun FreeScanDialog(title: String, sources: List<String>, onOpenServers: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by Store.freeStatus.collectAsStateWithLifecycle()
    val found by Store.freeFound.collectAsStateWithLifecycle()
    var running by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun toast(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_SHORT).show()
    fun finish(add: Boolean) {
        job?.cancel(); job = null; running = false
        val n = if (add) Store.addFreeBatch() else { Store.discardFreeBatch(); 0 }
        toast(if (add) (if (n > 0) "$n کانفیگ سالم اضافه شد" else "کانفیگ سالمی پیدا نشد (${Store.freeStatus.value})") else "این نوبت لغو شد")
        onClose()
        if (n > 0) onOpenServers()
    }
    AlertDialog(
        onDismissRequest = { if (!running) onClose() },
        containerColor = DialogBg,
        title = { Text(title, color = TextHi) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("این کانفیگ‌ها توسط ما رد یا تأیید نمی‌شوند.", color = Amber, fontSize = 13.sp)
                if (running) {
                    Text(status.ifBlank { "در حال آماده‌سازی…" }, color = TextHi, fontSize = 13.sp)
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Mint, trackColor = Color.White.copy(alpha = 0.10f))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("کانفیگ سالم پیدا شده", color = TextLo, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text(found.size.toString(), color = Mint, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                } else Text("اسکن هر زمان قابل توقف است.", color = TextLo, fontSize = 13.sp)
            }
        },
        confirmButton = {
            if (running) Row {
                TextButton(onClick = { finish(false) }) { Text("لغو و حذف", color = Rose) }
                TextButton(onClick = { finish(true) }) { Text("توقف و افزودن (${found.size})", color = Mint) }
            } else TextButton(onClick = {
                Store.discardFreeBatch(); running = true
                job = scope.launch {
                    try {
                        Store.discoverFree(sources)
                        finish(true)
                    } catch (_: CancellationException) {
                    } catch (e: Exception) {
                        Store.discardFreeBatch(); running = false
                        toast("دریافت ناموفق بود: ${e.message ?: "خطای نامشخص"}")
                    }
                }
            }) { Text("شروع", color = Cyan) }
        },
        dismissButton = { if (!running) TextButton(onClick = onClose) { Text("بستن", color = TextLo) } },
    )
}

