package app.lightyin.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.basic.Text

class CategoryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DouyinApi.initialize(this)
        enableEdgeToEdge()
        val channel = intent.getStringExtra(EXTRA_CHANNEL).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { channel }
        setContent {
            MiuixTheme(controller = remember { ThemeController(ColorSchemeMode.System) }) {
                CategoryPage(title, channel, ::finish) { videos, index ->
                openPlayer(videos, index)
                }
            }
        }
    }

    companion object {
        const val EXTRA_CHANNEL = "channel"
        const val EXTRA_TITLE = "title"
    }
}

@androidx.compose.runtime.Composable
private fun CategoryPage(title: String, channel: String, onBack: () -> Unit, onPlay: (List<VideoItem>, Int) -> Unit) {
    var result by remember(channel) { mutableStateOf(FeedResult(emptyList(), "正在加载频道…")) }
    var loading by remember(channel) { mutableStateOf(true) }
    var refreshToken by remember(channel) { mutableIntStateOf(0) }
    LaunchedEffect(channel, refreshToken) {
        loading = true
        result = try { withContext(Dispatchers.IO) { DouyinApi.categoryFeed(channel) } }
        catch (e: Exception) { FeedResult(emptyList(), e.message ?: "频道加载失败") }
        loading = false
    }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            SmallTopAppBar(title = title, navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Back), contentDescription = "返回发现")
                }
            })
        },
    ) { padding ->
        VideoFeed(
            videos = result.videos, message = result.message, loading = loading,
            contentPadding = padding, nestedScroll = null,
            onRefresh = { refreshToken++ },
            onPlay = { index -> onPlay(result.videos, index) },
        )
    }
}
