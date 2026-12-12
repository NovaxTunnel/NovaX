package app.novax.client.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.novax.client.R
import app.novax.client.core.LinkParser
import app.novax.client.core.Profile
import app.novax.client.core.SubscriptionInfo
import app.novax.client.core.fmtBytes
import app.novax.client.data.Store
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch

class PortraitCaptureActivity : com.journeyapps.barcodescanner.CaptureActivity()


private fun copyToClipboard(ctx: Context, text: String) {
    val ok = runCatching {
        val cm = ctx.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("NovaX", text))
        // Read back so we only say "copied" when the clipboard really holds the link.
        cm.primaryClip?.getItemAt(0)?.text?.toString() == text || text.length > 50_000
    }.getOrDefault(false)
    Toast.makeText(ctx, if (ok) ctx.getString(R.string.copied) else "کپی نشد", Toast.LENGTH_SHORT).show()
}

@Composable
fun ServersScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val profiles by Store.profiles.collectAsStateWithLifecycle()
    val subs by Store.subs.collectAsStateWithLifecycle()
    val subscriptionInfo by Store.subscriptionInfo.collectAsStateWithLifecycle()
    val selectedSub by Store.selectedSubId.collectAsStateWithLifecycle()
    val sel by Store.selectedId.collectAsStateWithLifecycle()
    val pings by Store.pings.collectAsStateWithLifecycle()
    val st by Store.settings.collectAsStateWithLifecycle()
    val shown = remember(profiles, pings, st.sortByPing) { Store.sortedProfiles(profiles, pings, st.sortByPing) }
    var menu by remember { mutableStateOf(false) }
    var subDialog by remember { mutableStateOf(false) }
    var wgDialog by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var busySub by remember { mutableStateOf<String?>(null) }
    var busyAll by remember { mutableStateOf(false) }
    var busyPingSub by remember { mutableStateOf<String?>(null) }
    var busyPingOne by remember { mutableStateOf<String?>(null) }
    var section by remember { mutableStateOf(0) }
    var subPicker by remember { mutableStateOf(false) }

    fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
    fun toastImport(n: Int) =
        toast(if (n > 0) ctx.getString(R.string.imported_n, n) else ctx.getString(R.string.nothing_imported))

    fun refresh(sub: app.novax.client.core.Subscription) {
        scope.launch {
            busySub = sub.id
            try {
                val n = Store.refreshSub(sub)
                toast(if (n > 0) ctx.getString(R.string.updated_n, n) else ctx.getString(R.string.nothing_imported))
            } catch (e: Exception) {
                toast(e.message?.takeIf { it.isNotBlank() } ?: ctx.getString(R.string.update_failed))
            } finally {
                busySub = null
            }
        }
    }

    fun pingSub(subId: String) {
        if (busyPingSub != null || testing) return
        scope.launch {
            busyPingSub = subId
            try { Store.pingSub(subId) } catch (_: Exception) { }
            busyPingSub = null
        }
    }

    fun pingOne(profileId: String) {
        if (busyPingOne == profileId) return
        scope.launch {
            busyPingOne = profileId
            try { Store.pingOne(profileId) } catch (_: Exception) { }
            busyPingOne = null
        }
    }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { r ->
        val c = r.contents
        if (c != null) toastImport(Store.importText(c))
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = runCatching {
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    val bytes = input.readBytes()
                    if (bytes.size > 2_000_000) "" else String(bytes, Charsets.UTF_8)
                }
            }.getOrNull()
            if (text.isNullOrBlank()) toast(ctx.getString(R.string.nothing_imported))
            else toastImport(Store.importText(text.removePrefix("\uFEFF")))
        }
    }

    fun paste() {
        val text = (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
        if (text.isNullOrBlank()) { toast(ctx.getString(R.string.clipboard_empty)); return }
        val t = text.trim()
        if (t.startsWith("http", true) && !t.contains('\n') && !t.contains(' ')) {
            val added = Store.addSub("", t); Store.selectSubscription(added.id); section = 1; refresh(added)
        } else toastImport(Store.importText(t))
    }

    fun refreshAll() {
        if (busyAll) return
        scope.launch {
            busyAll = true
            var failed = 0
            try {
                subs.forEach { sub ->
                    busySub = sub.id
                    try { Store.refreshSub(sub) } catch (_: Exception) { failed++ }
                }
                toast(ctx.getString(if (failed == 0) R.string.update_all_done else R.string.update_failed))
            } finally {
                busySub = null
                busyAll = false
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.servers), color = TextHi, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (section == 0) {
                IconButton(onClick = { subDialog = true }) { Icon(Icons.Rounded.Add, "افزودن اشتراک", tint = Cyan) }
                IconButton(onClick = { refreshAll() }, enabled = subs.isNotEmpty() && !busyAll) {
                    if (busyAll) CircularProgressIndicator(Modifier.size(20.dp), color = Cyan, strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Refresh, stringResource(R.string.update_all), tint = if (subs.isNotEmpty()) Cyan else TextLo)
                }
            } else {
                IconButton(onClick = {
                    if (!testing) scope.launch {
                        testing = true
                        try {
                            val ids = profiles.filter { if (selectedSub == "__local__") it.subId == null else it.subId == selectedSub }.map { it.id }
                            Store.pingProfiles(ids)
                        } catch (_: Exception) { toast("Server test failed. Check your connection and try again.") }
                        finally { testing = false }
                    }
                }, enabled = !testing) {
                    if (testing) CircularProgressIndicator(Modifier.size(22.dp), color = Cyan, strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Speed, stringResource(R.string.test_all), tint = Cyan)
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.Add, null, tint = TextHi) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.paste_clipboard)) }, leadingIcon = { Icon(Icons.Rounded.ContentPaste, null) }, onClick = { menu = false; paste() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.scan_qr)) }, leadingIcon = { Icon(Icons.Rounded.QrCodeScanner, null) }, onClick = {
                            menu = false
                            scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("").setBeepEnabled(false).setOrientationLocked(false).setCaptureActivity(PortraitCaptureActivity::class.java))
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.import_file)) }, leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) }, onClick = { menu = false; filePicker.launch(arrayOf("*/*")) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.add_wireguard)) }, leadingIcon = { Icon(Icons.Rounded.VpnKey, null) }, onClick = { menu = false; wgDialog = true })
                        DropdownMenuItem(text = { Text(stringResource(if (st.sortByPing) R.string.sort_original else R.string.sort_ping)) }, leadingIcon = { Icon(Icons.Rounded.Sort, null) }, onClick = { menu = false; Store.updateSettings { it.copy(sortByPing = !it.sortByPing) } })
                        DropdownMenuItem(text = { Text(stringResource(R.string.select_best)) }, leadingIcon = { Icon(Icons.Rounded.Star, null) }, onClick = { menu = false; Store.bestProfile()?.let { Store.select(it.id) } ?: toast(ctx.getString(R.string.test_first)) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.delete_failed)) }, leadingIcon = { Icon(Icons.Rounded.DeleteSweep, null) }, onClick = { menu = false; toast(ctx.getString(R.string.deleted_n, Store.deleteFailed())) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.export_all)) }, leadingIcon = { Icon(Icons.Rounded.IosShare, null) }, onClick = { menu = false; copyToClipboard(ctx, Store.exportAll()) })
                    }
                }
            }
        }
        TabRow(selectedTabIndex = section, containerColor = Color.Transparent) {
            Tab(selected = section == 0, onClick = { section = 0 }, text = { Text("اشتراک‌ها") })
            Tab(selected = section == 1, onClick = { section = 1 }, text = { Text("کانفیگ‌ها") })
        }
        Text(if (section == 0) "اشتراک‌ها را مدیریت و مرتب کنید؛ با انتخاب هر اشتراک، کانفیگ‌های آن را در بخش کانفیگ‌ها ببینید." else "کانفیگ‌های اشتراک انتخاب‌شده؛ برای تغییر اشتراک از فهرست زیر استفاده کنید.", color = TextLo, fontSize = 11.sp, modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 4.dp))
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (section == 0) {
                items(subs, key = { "subscription-${it.id}" }) { sub ->
                    var subMenu by remember(sub.id) { mutableStateOf(false) }
                    GlassCard(Modifier.fillMaxWidth(), onClick = { Store.selectSubscription(sub.id); section = 1 }) {
                        Column(Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Link, null, tint = Violet, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(sub.name, color = TextHi, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${shown.count { it.subId == sub.id }} کانفیگ", color = TextLo, fontSize = 11.sp)
                            }
                            if (busyPingSub == sub.id) CircularProgressIndicator(Modifier.size(19.dp), color = Cyan, strokeWidth = 2.dp)
                            else IconButton(onClick = { pingSub(sub.id) }, enabled = busyPingSub == null && !testing, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Speed, "تست پینگ", tint = Cyan) }
                            if (busySub == sub.id) CircularProgressIndicator(Modifier.size(19.dp), color = Cyan, strokeWidth = 2.dp)
                            else IconButton(onClick = { refresh(sub) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Refresh, "به‌روزرسانی", tint = Cyan) }
                            Box {
                                IconButton(onClick = { subMenu = true }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.MoreVert, null, tint = TextLo) }
                                DropdownMenu(expanded = subMenu, onDismissRequest = { subMenu = false }) {
                                    val index = subs.indexOfFirst { it.id == sub.id }
                                    DropdownMenuItem(text = { Text("انتقال به بالا") }, leadingIcon = { Icon(Icons.Rounded.ArrowUpward, null) }, enabled = index > 0, onClick = { subMenu = false; Store.moveSubscription(sub.id, -1) })
                                    DropdownMenuItem(text = { Text("انتقال به پایین") }, leadingIcon = { Icon(Icons.Rounded.ArrowDownward, null) }, enabled = index < subs.lastIndex, onClick = { subMenu = false; Store.moveSubscription(sub.id, 1) })
                                    if (sub.url != "novax://free") DropdownMenuItem(text = { Text(stringResource(R.string.copy_sub_link)) }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) }, onClick = { subMenu = false; copyToClipboard(ctx, sub.url) })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.delete), color = Rose) }, leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = Rose) }, onClick = { subMenu = false; Store.deleteSub(sub.id) })
                                }
                            }
                            Icon(Icons.Rounded.ChevronRight, null, tint = TextLo)
                        }
                        subscriptionInfo[sub.id]?.let { SubscriptionInfoCard(it) }
                        }
                    }
                }
                val localCount = shown.count { it.subId == null }
                if (localCount > 0) item(key = "local-subscription") {
                    GlassCard(Modifier.fillMaxWidth(), onClick = { Store.selectSubscription("__local__"); section = 1 }) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.FolderOpen, null, tint = Cyan)
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.local_config_group), color = TextHi, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Text("$localCount کانفیگ", color = TextLo, fontSize = 11.sp)
                            Icon(Icons.Rounded.ChevronRight, null, tint = TextLo)
                        }
                    }
                }
                if (subs.isEmpty() && localCount == 0) item {
                    Column(Modifier.fillMaxWidth().padding(top = 52.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.Link, null, tint = Violet, modifier = Modifier.size(44.dp))
                        Spacer(Modifier.height(12.dp))
                        Text("هنوز اشتراکی اضافه نشده است.", color = TextHi)
                        Text("برای افزودن اشتراک، دکمهٔ + بالای صفحه را بزنید.", color = TextLo, fontSize = 12.sp)
                    }
                }
            } else {
                item(key = "config-sub-filter") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            OutlinedButton(onClick = { subPicker = true }, modifier = Modifier.fillMaxWidth()) {
                                Text(subs.firstOrNull { it.id == selectedSub }?.name ?: if (selectedSub == "__local__") stringResource(R.string.local_config_group) else "انتخاب اشتراک", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Icon(Icons.Rounded.ArrowDropDown, null)
                            }
                            DropdownMenu(expanded = subPicker, onDismissRequest = { subPicker = false }) {
                                subs.forEach { sub -> DropdownMenuItem(text = { Text(sub.name) }, onClick = { Store.selectSubscription(sub.id); subPicker = false }) }
                                DropdownMenuItem(text = { Text(stringResource(R.string.local_config_group)) }, onClick = { Store.selectSubscription("__local__"); subPicker = false })
                            }
                        }
                        val activeSub = subs.firstOrNull { it.id == selectedSub }
                        if (activeSub != null) {
                            IconButton(onClick = { refresh(activeSub) }, enabled = busySub != activeSub.id) { Icon(Icons.Rounded.Refresh, null, tint = Cyan) }
                            IconButton(onClick = { pingSub(activeSub.id) }, enabled = busyPingSub == null && !testing) { Icon(Icons.Rounded.Speed, null, tint = Cyan) }
                        }
                    }
                }
                val configProfiles = if (selectedSub == "__local__") shown.filter { it.subId == null } else shown.filter { it.subId == selectedSub }
                if (configProfiles.isEmpty()) item {
                    Text("برای این اشتراک هنوز کانفیگی دریافت نشده است. اشتراک را به‌روزرسانی کنید.", color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                } else items(configProfiles, key = { "config-${it.id}" }) { p ->
                    ServerRow(p, selected = (sel ?: profiles.firstOrNull()?.id) == p.id, ping = pings[p.id], isBridge = st.bridgeLink.trim() == p.link, busyPing = busyPingOne == p.id, onPing = { pingOne(p.id) })
                }
            }
        }
    }

    if (wgDialog) {
        var name by remember { mutableStateOf("") }
        var endpoint by remember { mutableStateOf("") }
        var priv by remember { mutableStateOf("") }
        var addr by remember { mutableStateOf("") }
        var pub by remember { mutableStateOf("") }
        var psk by remember { mutableStateOf("") }
        var mtu by remember { mutableStateOf("") }
        var reserved by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { wgDialog = false },
            containerColor = DialogBg,
            title = { Text(stringResource(R.string.add_wireguard), color = TextHi) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    NovaField(name, { name = it }, stringResource(R.string.sub_name))
                    NovaField(endpoint, { endpoint = it }, stringResource(R.string.wg_endpoint), hint = "example.com:51820")
                    NovaField(priv, { priv = it }, stringResource(R.string.wg_private_key))
                    NovaField(addr, { addr = it }, stringResource(R.string.wg_address), hint = "172.16.0.2/32, fd00::2/128")
                    NovaField(pub, { pub = it }, stringResource(R.string.wg_public_key))
                    NovaField(psk, { psk = it }, stringResource(R.string.wg_psk))
                    NovaField(mtu, { mtu = it }, "MTU", number = true)
                    NovaField(reserved, { reserved = it }, "Reserved", hint = "1,2,3")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val conf = buildString {
                        appendLine("[Interface]")
                        appendLine("PrivateKey = ${priv.trim()}")
                        appendLine("Address = ${addr.trim()}")
                        if (mtu.isNotBlank()) appendLine("MTU = ${mtu.trim()}")
                        if (reserved.isNotBlank()) appendLine("Reserved = ${reserved.trim()}")
                        appendLine("[Peer]")
                        appendLine("PublicKey = ${pub.trim()}")
                        if (psk.isNotBlank()) appendLine("PresharedKey = ${psk.trim()}")
                        appendLine("Endpoint = ${endpoint.trim()}")
                        appendLine("AllowedIPs = 0.0.0.0/0, ::/0")
                    }
                    val parsed = LinkParser.parseAny(conf)
                    toastImport(Store.addProfiles(parsed))
                    wgDialog = false
                }) { Text(stringResource(R.string.save), color = Cyan) }
            },
            dismissButton = { TextButton(onClick = { wgDialog = false }) { Text(stringResource(R.string.cancel), color = TextLo) } },
        )
    }

    if (subDialog) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { subDialog = false },
            containerColor = DialogBg,
            title = { Text(stringResource(R.string.add_subscription), color = TextHi) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    NovaField(name, { name = it }, stringResource(R.string.sub_name))
                    NovaField(url, { url = it }, stringResource(R.string.sub_url))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (url.isNotBlank()) {
                        val s = Store.addSub(name, url)
                        Store.selectSubscription(s.id)
                        section = 1
                        refresh(s)
                        subDialog = false
                    }
                }) { Text(stringResource(R.string.save), color = Cyan) }
            },
            dismissButton = { TextButton(onClick = { subDialog = false }) { Text(stringResource(R.string.cancel), color = TextLo) } },
        )
    }
}

@Composable
private fun SubscriptionInfoCard(info: SubscriptionInfo) {
    val total = info.totalBytes
    val expire = info.expireAtEpochSeconds
    val daysLeft = expire?.let {
        val remaining = it * 1000L - System.currentTimeMillis()
        if (remaining <= 0L) 0L else (remaining + 86_399_999L) / 86_400_000L
    }
    val progress = if (total != null && total > 0L) {
        (info.usedBytes.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
    } else 0f

    Column(
        Modifier.fillMaxWidth()
            .padding(top = 10.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(DialogBg.copy(alpha = 0.62f))
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.DataUsage, null, tint = Cyan, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text("مصرف حجم", color = TextHi, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(
                if (total == null) "حجم نامحدود" else "${fmtBytes(info.usedBytes)} / ${fmtBytes(total)}",
                color = if (total == null) Mint else TextHi,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (total != null) {
            Box(
                Modifier.fillMaxWidth().height(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(TextLo.copy(alpha = 0.20f)),
            ) {
                Box(
                    Modifier.fillMaxWidth(progress).height(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Cyan),
                )
            }
            Text(
                "${(progress * 100).toInt()}٪ مصرف شده",
                color = TextLo,
                fontSize = 10.sp,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Schedule, null, tint = Violet, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text("زمان اشتراک", color = TextLo, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            Text(
                when {
                    expire == null -> "زمان نامحدود"
                    daysLeft == 0L -> "منقضی شده"
                    else -> "$daysLeft روز باقی‌مانده"
                },
                color = if (daysLeft == 0L) Rose else TextHi,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun ServerRow(p: Profile, selected: Boolean, ping: Long?, isBridge: Boolean, busyPing: Boolean = false, onPing: () -> Unit = {}) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    GlassCard(
        Modifier.fillMaxWidth(),
        onClick = { Store.select(p.id) },
        backgroundColor = if (selected) Mint.copy(alpha = 0.22f) else null,
        borderBrush = if (selected) androidx.compose.ui.graphics.SolidColor(Mint) else null,
        borderWidth = if (selected) 2.dp else 1.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(protoColor(p.type).copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) { Text(protoLabel(p.type), color = protoColor(p.type), fontWeight = FontWeight.Bold, fontSize = 14.sp) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, color = TextHi, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(profileSubtitle(p), color = TextLo, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (isBridge) Text(stringResource(R.string.bridge_badge), color = Mint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            if (selected) Icon(Icons.Rounded.CheckCircle, null, tint = Mint, modifier = Modifier.size(22.dp).padding(end = 2.dp))
            if (busyPing) CircularProgressIndicator(Modifier.size(18.dp), color = Cyan, strokeWidth = 2.dp)
            PingChip(ping)
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.MoreVert, null, tint = TextLo) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("تست پینگ") },
                        leadingIcon = { Icon(Icons.Rounded.Speed, null) },
                        onClick = { menu = false; onPing() })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.copy_link)) },
                        leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                        onClick = { menu = false; copyToClipboard(context, p.link) })
                    DropdownMenuItem(
                        text = { Text(stringResource(if (isBridge) R.string.unset_bridge else R.string.set_bridge)) },
                        leadingIcon = { Icon(Icons.Rounded.Hub, null) },
                        onClick = {
                            menu = false
                            Store.updateSettings { if (isBridge) it.copy(bridgeLink = "") else it.copy(bridgeLink = p.link, bridgeOn = true) }
                        })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.rename)) },
                        leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                        onClick = { menu = false; rename = true })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.duplicate)) },
                        leadingIcon = { Icon(Icons.Rounded.ControlPointDuplicate, null) },
                        onClick = { menu = false; Store.duplicateProfile(p.id) })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.delete), color = Rose) },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = Rose) },
                        onClick = { menu = false; Store.deleteProfile(p.id) })
                }
            }
        }
    }
    if (rename) {
        var name by remember { mutableStateOf(p.name) }
        AlertDialog(
            onDismissRequest = { rename = false },
            containerColor = DialogBg,
            title = { Text(stringResource(R.string.rename), color = TextHi) },
            text = { NovaField(name, { name = it }, stringResource(R.string.sub_name)) },
            confirmButton = {
                TextButton(onClick = { if (name.isNotBlank()) Store.renameProfile(p.id, name.trim()); rename = false }) {
                    Text(stringResource(R.string.save), color = Cyan)
                }
            },
            dismissButton = { TextButton(onClick = { rename = false }) { Text(stringResource(R.string.cancel), color = TextLo) } },
        )
    }
}
