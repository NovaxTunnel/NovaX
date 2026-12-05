package app.novax.client.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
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
import app.novax.client.data.RemoteSources
import app.novax.client.data.Store
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun FreeScreen(onOpenServers: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val subs by Store.subs.collectAsStateWithLifecycle()
    val appSettings by Store.settings.collectAsStateWithLifecycle()
    var scanSource by remember { mutableStateOf<List<String>?>(null) }
    var scanTitle by remember { mutableStateOf("") }
    var subsOpen by remember { mutableStateOf(true) }
    var subList by remember { mutableStateOf(RemoteSources.subscriptions(ctx)) }
    var refreshing by remember { mutableStateOf(false) }
    var busyUrl by remember { mutableStateOf<String?>(null) }
    fun reload() { subList = RemoteSources.subscriptions(ctx) }
    fun toast(message: String) = Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()

    LaunchedEffect(Unit) {
        if (RemoteSources.refresh(ctx)) reload()
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("رایگان", color = TextHi, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
        Text("فقط دو ابزار در دسترس است: اسکن و آزمایش کانفیگ‌های عمومی، و اشتراک‌های رایگان آماده.", color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp))

        FreeMethod(Icons.Rounded.Search, "۱) اسکن کانفیگ‌های رایگان", "از منابع عمومی ایرانی و جهانی دریافت می‌کند، موارد تکراری و نامعتبر را کنار می‌گذارد و کانفیگ‌های پاسخ‌گو را جدا می‌کند.", "شروع اسکن", appSettings.buttonColors["scan_free"]?.let { Color(it.toULong()) }) {
            scanTitle = "اسکن کانفیگ‌های عمومی"
            scanSource = RemoteSources.listSources(ctx)
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Rounded.Link)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("۲) اشتراک‌های رایگان آماده", color = TextHi, fontWeight = FontWeight.SemiBold)
                    Text("منبع را اضافه و همان‌جا دریافت یا به‌روزرسانی کن؛ کانفیگ‌های قبلی تا دریافت نتیجهٔ معتبر حفظ می‌شوند.", color = TextLo, fontSize = 12.sp)
                }
                IconButton(onClick = { subsOpen = !subsOpen }) {
                    Icon(if (subsOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = Cyan)
                }
            }
            if (subsOpen) {
                if (refreshing) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Mint)
                subList.forEach { (name, url) ->
                    val added = subs.any { it.url == url }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, color = TextHi, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (busyUrl == url) CircularProgressIndicator(Modifier.size(20.dp), color = Cyan, strokeWidth = 2.dp)
                        else NovaChip(if (added) "به‌روزرسانی" else "افزودن", true, customColor = appSettings.buttonColors["free_sub_add"]?.let { Color(it.toULong()) }, onClick = {
                            if (busyUrl != null) return@NovaChip
                            scope.launch {
                                busyUrl = url
                                try {
                                    val (sub, isNew) = Store.addFreeSubscription(name, url)
                                    val count = Store.refreshSub(sub)
                                    toast(if (count > 0) "$count کانفیگ از «$name» دریافت شد" else "کانفیگ جدیدی دریافت نشد؛ موارد قبلی حفظ شدند")
                                    if (isNew && count > 0) onOpenServers()
                                } catch (e: Exception) {
                                    toast("دریافت ناموفق بود: ${e.message ?: "خطای شبکه"}")
                                } finally { busyUrl = null }
                            }
                        })
                    }
                }
                Spacer(Modifier.height(6.dp))
                NovaChip(if (refreshing) "در حال به‌روزرسانی…" else "به‌روزرسانی فهرست منابع", false, customColor = appSettings.buttonColors["refresh_sources"]?.let { Color(it.toULong()) }, onClick = {
                    if (!refreshing) scope.launch {
                        refreshing = true
                        val ok = RemoteSources.refresh(ctx)
                        reload()
                        toast(if (ok) "فهرست منابع به‌روز شد" else "به‌روزرسانی آنلاین ممکن نشد")
                        refreshing = false
                    }
                })
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    scanSource?.let { sources -> FreeScanDialog(scanTitle, sources, onOpenServers) { scanSource = null } }
}

@Composable
private fun IconBadge(icon: ImageVector) {
    Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Accent), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun FreeMethod(icon: ImageVector, title: String, desc: String, action: String, actionColor: Color?, onClick: () -> Unit) {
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
        NovaChip(action, true, customColor = actionColor, onClick = onClick)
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
                Text("فقط مواردی که آزمایش اولیه را با موفقیت رد کنند برای افزودن پیشنهاد می‌شوند؛ نتیجه به شبکه و سرور مقصد هم بستگی دارد.", color = TextLo, fontSize = 12.sp)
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

