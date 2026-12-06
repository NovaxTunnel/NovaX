package app.novax.client.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.novax.client.data.Store
import app.novax.client.data.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun NovaApp(onToggle: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showApps by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<UpdateChecker.Info?>(null) }
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        updateInfo = withContext(Dispatchers.IO) {
            UpdateChecker.latest(app.novax.client.BuildConfig.VERSION_NAME)
        }
    }
    val st by Store.settings.collectAsStateWithLifecycle()
    if (ThemeState.index != st.theme) ThemeState.index = st.theme
    if (ThemeState.glow != st.glow) ThemeState.glow = st.glow
    if (ThemeState.paletteStyle != st.paletteStyle) ThemeState.paletteStyle = st.paletteStyle
    LaunchedEffect(Unit) { runCatching { Store.autoRefreshFreeSubs() } }
    val stateHolder = rememberSaveableStateHolder()
    NovaBackground {
        Column(Modifier.fillMaxSize()) {
            updateInfo?.let { update ->
                Row(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF245B91))
                        .clickable {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.url)))
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("نسخهٔ جدید ${update.version} منتشر شده", color = Color.White, fontSize = 14.sp)
                        Text("برای دانلود کلیک کنید", color = Color.White.copy(alpha = 0.88f), fontSize = 12.sp)
                    }
                }
            }
            Box(Modifier.weight(1f)) {
                AnimatedContent(
                    targetState = tab,
                    transitionSpec = {
                        (fadeIn(tween(240)) + slideInHorizontally(tween(260)) { it / 14 }) togetherWith
                            (fadeOut(tween(170)) + slideOutHorizontally(tween(190)) { -it / 20 })
                    },
                    label = "NovaX-page-transition",
                ) { page ->
                    stateHolder.SaveableStateProvider(page) {
                        when (page) {
                            0 -> HomeScreen(onToggle) { tab = 1 }
                            1 -> ServersScreen()
                            2 -> FreeScreen { tab = 1 }
                            else -> SettingsScreen(onPickApps = { showApps = true })
                        }
                    }
                }
            }
            BottomBar(tab) { tab = it }
        }
        if (showApps) AppPicker { showApps = false }
    }
}
