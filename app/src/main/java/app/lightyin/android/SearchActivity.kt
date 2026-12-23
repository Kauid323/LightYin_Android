package app.lightyin.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

class SearchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DouyinApi.initialize(this)
        enableEdgeToEdge()
        setContent {
            MiuixTheme(controller = remember { ThemeController(ColorSchemeMode.System) }) {
                SearchPage(onBack = ::finish, onPlay = { videos, index -> openPlayer(videos, index) })
            }
        }
    }
}

@Composable
private fun SearchPage(onBack: () -> Unit, onPlay: (List<VideoItem>, Int) -> Unit) {
    val state = rememberTextFieldState()
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf(FeedResult(emptyList(), "输入关键词，搜索精选视频。")) }
    var loading by remember { mutableStateOf(false) }

    fun submit() {
        val keyword = state.text.toString().trim()
        if (keyword.isEmpty()) return
        scope.launch {
            loading = true
            result = try { DouyinApi.search(keyword) }
            catch (e: Exception) { FeedResult(emptyList(), e.message ?: "搜索失败，请稍后重试。") }
            finally { loading = false }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            SmallTopAppBar(
                title = "搜索",
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Back), contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextField(
                    state = state,
                    label = "搜索视频或作者",
                    useLabelAsPlaceholder = true,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = ::submit, enabled = !loading) {
                    Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Search), contentDescription = "开始搜索")
                }
            }
            AnimatedContent(
                targetState = result.videos.isNotEmpty(),
                transitionSpec = {
                    (fadeIn(tween(220)) + scaleIn(initialScale = 0.985f, animationSpec = tween(220))) togetherWith
                        (fadeOut(tween(150)) + scaleOut(targetScale = 0.99f, animationSpec = tween(150)))
                },
                label = "search-results-transition",
            ) { hasResults ->
                if (!hasResults) {
                    Column(Modifier.fillMaxSize()) {
                        Spacer(Modifier.height(20.dp))
                        Text(
                            text = if (loading) "正在搜索…" else result.message.orEmpty(),
                            style = MiuixTheme.textStyles.body2,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                    }
                } else {
                    VideoFeed(
                        videos = result.videos,
                        message = result.message,
                        loading = loading,
                        contentPadding = PaddingValues(0.dp),
                        nestedScroll = null,
                        onRefresh = ::submit,
                        onPlay = { index -> onPlay(result.videos, index) },
                    )
                }
            }
        }
    }
}
