package app.novax.client.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.novax.client.data.Store

@Composable
fun NovaApp(onToggle: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showApps by remember { mutableStateOf(false) }
    val st by Store.settings.collectAsStateWithLifecycle()
    if (ThemeState.index != st.theme) ThemeState.index = st.theme
    if (ThemeState.glow != st.glow) ThemeState.glow = st.glow
    if (ThemeState.paletteStyle != st.paletteStyle) ThemeState.paletteStyle = st.paletteStyle
    LaunchedEffect(Unit) { runCatching { Store.autoRefreshFreeSubs() } }
    NovaBackground {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                when (tab) {
                    0 -> HomeScreen(onToggle) { tab = 1 }
                    1 -> ServersScreen()
                    2 -> FreeScreen { tab = 1 }
                    else -> SettingsScreen(onPickApps = { showApps = true })
                }
            }
            BottomBar(tab) { tab = it }
        }
        if (showApps) AppPicker { showApps = false }
    }
}
