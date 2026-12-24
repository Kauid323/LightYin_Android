package app.lightyin.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Compass
import top.yukonga.miuix.kmp.icon.symbol.Contacts
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.LikeSelected
import top.yukonga.miuix.kmp.icon.symbol.Profile
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Video
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

private enum class MainTab(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Home("首页", MiuixIcons.Symbol.HomeScreen.toImageVector()),
    Following("关注", MiuixIcons.Symbol.Contacts.toImageVector()),
    Discover("发现", MiuixIcons.Symbol.Compass.toImageVector()),
    Mine("我的", MiuixIcons.Symbol.Profile.toImageVector()),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DouyinApi.initialize(this)
        enableEdgeToEdge()
        setContent {
            MiuixTheme(controller = remember { ThemeController(ColorSchemeMode.System) }) {
                LightYinApp(
                    onSearch = { startActivity(Intent(this, SearchActivity::class.java)) },
                    onPlay = { videos, index -> openPlayer(videos, index) },
                    onLogin = { startActivity(Intent(this, LoginActivity::class.java)) },
                )
            }
        }
    }

}

@Composable
private fun LightYinApp(
    onSearch: () -> Unit,
    onPlay: (List<VideoItem>, Int) -> Unit,
    onLogin: () -> Unit,
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var homeSubtab by remember { mutableIntStateOf(0) }
    var refreshToken by remember { mutableIntStateOf(0) }
    var feed by remember(selectedTab, homeSubtab, refreshToken) { mutableStateOf(FeedResult(emptyList())) }
    var categories by remember { mutableStateOf<List<DiscoverCategory>>(emptyList()) }
    var loading by remember(selectedTab, homeSubtab, refreshToken) { mutableStateOf(true) }

    LaunchedEffect(selectedTab, homeSubtab, refreshToken) {
        when (selectedTab) {
            0, 1 -> feed = try {
                if (selectedTab == 0) DouyinApi.homeFeed(documentary = homeSubtab == 1)
                else DouyinApi.followingFeed()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FeedResult(emptyList(), e.message ?: "连接失败，请检查网络后重试。")
            }
            2 -> if (categories.isEmpty()) {
                try {
                    categories = DouyinApi.discoverCategories()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    categories = emptyList()
                }
            }
        }
        loading = false
    }

    suspend fun loadMore() {
        // 翻页与首次刷新使用相同的 refresh_index，避免每次滑动都递增标记触发风控。
        val page = DouyinApi.homeFeedPage(1, feed.cursor)
        val merged = (feed.videos + page.videos).distinctBy { it.id }
        feed = page.copy(videos = merged, message = null, hasMore = page.hasMore && merged.size > feed.videos.size)
    }

    val scrollBehavior = MiuixScrollBehavior()
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = when (selectedTab) { 0 -> "轻音"; 1 -> "关注"; 2 -> "发现"; else -> "我的" },
                expandable = false,
                scrollBehavior = if (selectedTab < 2) scrollBehavior else null,
                actions = {
                    if (selectedTab == 0) {
                        IconButton(onClick = onSearch) {
                            Icon(
                                painter = rememberSymbolPainter(MiuixIcons.Symbol.Search),
                                contentDescription = "搜索视频",
                            )
                        }
                    }
                },
                bottomContent = {
                    if (selectedTab == 0) {
                        TabRow(
                            tabs = listOf("推荐", "纪录片"),
                            selectedTabIndex = homeSubtab,
                            onTabSelected = { homeSubtab = it },
                            modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 4.dp),
                        )
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                MainTab.entries.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = tab.icon,
                        label = tab.label,
                    )
                }
            }
        },
    ) { padding ->
        AnimatedContent(
            targetState = selectedTab,
            transitionSpec = {
                if (targetState >= initialState) {
                    (slideInHorizontally(tween(240)) { it / 9 } + fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(tween(180)) { -it / 14 } + fadeOut(tween(160)))
                } else {
                    (slideInHorizontally(tween(240)) { -it / 9 } + fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(tween(180)) { it / 14 } + fadeOut(tween(160)))
                }
            },
            label = "main-tab-transition",
        ) { tab ->
            when (tab) {
                0, 1 -> VideoFeed(
                    videos = feed.videos,
                    message = feed.message,
                    loading = loading,
                    contentPadding = padding,
                    nestedScroll = if (tab == selectedTab && tab < 2) scrollBehavior.nestedScrollConnection else null,
                    onRefresh = { refreshToken++ },
                    onPlay = { index -> onPlay(feed.videos, index) },
                    onLoadMore = if (tab == 0 && selectedTab == 0 && homeSubtab == 0 && feed.hasMore) ::loadMore else null,
                )
                2 -> DiscoverPage(
                    categories = categories,
                    loading = loading,
                    padding = padding,
                    onSelect = { category ->
                        context.startActivity(Intent(context, CategoryActivity::class.java)
                            .putExtra(CategoryActivity.EXTRA_CHANNEL, category.channel)
                            .putExtra(CategoryActivity.EXTRA_TITLE, category.title))
                    },
                )
                else -> MinePage(
                    padding = padding,
                    onLogin = onLogin,
                    onResetDevice = {
                        DouyinApi.resetDeviceIdentity()
                        android.widget.Toast.makeText(
                            context.applicationContext,
                            "已重置设备标识，下次请求会重新注册设备。",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                        refreshToken++
                    },
                )
            }
        }
    }
}

@Composable
internal fun VideoFeed(
    videos: List<VideoItem>,
    message: String?,
    loading: Boolean,
    contentPadding: PaddingValues,
    nestedScroll: androidx.compose.ui.input.nestedscroll.NestedScrollConnection?,
    onRefresh: () -> Unit,
    onPlay: (Int) -> Unit = {},
    onLoadMore: (suspend () -> Unit)? = null,
) {
    if (videos.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(contentPadding), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(28.dp)) {
                Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Video), contentDescription = null, modifier = Modifier.size(42.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                Spacer(Modifier.height(12.dp))
                Text(text = message ?: if (loading) "正在加载…" else "暂时没有内容", style = MiuixTheme.textStyles.body1)
                Spacer(Modifier.height(12.dp))
                Text(
                    text = if (loading) "" else "点此重新加载",
                    style = MiuixTheme.textStyles.body2.copy(color = MiuixTheme.colorScheme.primary),
                    modifier = Modifier.clickable(enabled = !loading) { onRefresh() }.padding(8.dp),
                )
            }
        }
        return
    }
    val gridState = rememberLazyStaggeredGridState()
    var retry by remember { mutableIntStateOf(0) }
    var loadingMore by remember(videos.size) { mutableStateOf(false) }
    var loadError by remember(videos.size) { mutableStateOf<String?>(null) }
    val loadNext by rememberUpdatedState(onLoadMore)
    if (onLoadMore != null) {
        LaunchedEffect(gridState, videos.size, retry) {
            snapshotFlow { gridState.layoutInfo.visibleItemsInfo.any { it.index >= videos.size - 4 } }.first { it }
            loadingMore = true
            loadError = null
            try {
                loadNext?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loadError = (e as? ApiException)?.message ?: e.message ?: "加载失败"
            } finally {
                loadingMore = false
            }
        }
    }
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Fixed(2),
        state = gridState,
        modifier = Modifier.fillMaxSize().padding(contentPadding).then(if (nestedScroll != null) Modifier.nestedScroll(nestedScroll) else Modifier),
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalItemSpacing = 10.dp,
    ) {
        itemsIndexed(videos, key = { _, video -> video.id }) { index, video -> VideoCard(video) { onPlay(index) } }
        if (onLoadMore != null && (loadingMore || loadError != null)) {
            item(span = StaggeredGridItemSpan.FullLine) {
                Box(Modifier.fillMaxWidth().clickable(enabled = loadError != null) { retry++ }.padding(16.dp),
                    contentAlignment = Alignment.Center) {
                    Text(
                        text = loadError?.let { "$it\n点此重试" } ?: "正在加载更多…",
                        style = MiuixTheme.textStyles.body2,
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoCard(video: VideoItem, onClick: () -> Unit) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        cornerRadius = 16.dp,
        insideMargin = PaddingValues(0.dp),
    ) {
        val ratio = video.aspectRatio.takeIf { it.isFinite() && it > 0f } ?: 0.78f
        Box(
            modifier = Modifier.fillMaxWidth().padding(5.dp).aspectRatio(ratio).clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.surfaceVariant),
        ) {
            if (video.coverUrl.isNotBlank()) {
                AsyncImage(model = video.coverUrl, contentDescription = "视频封面：${video.title}", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Video), contentDescription = null, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
            Row(
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().background(androidx.compose.ui.graphics.Color(0x66000000)).padding(horizontal = 7.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = "◌ ${compactCount(video.comments)}", style = MiuixTheme.textStyles.footnote2.copy(color = androidx.compose.ui.graphics.Color.White))
                Text(text = formatDuration(video.durationMs), style = MiuixTheme.textStyles.footnote2.copy(color = androidx.compose.ui.graphics.Color.White))
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(top = 3.dp, bottom = 10.dp)) {
            Text(
                text = video.title,
                style = MiuixTheme.textStyles.body1.copy(fontWeight = FontWeight.Medium, fontSize = 14.sp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(9.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val authorModifier = Modifier.then(
                    if (video.userId.isNotBlank() || video.secUserId.isNotBlank()) Modifier.clickable {
                        UserDetailActivity.open(context, video.userId, video.secUserId, video.author, video.avatarUrl)
                    } else Modifier,
                )
                Row(modifier = authorModifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    if (video.avatarUrl.isNotBlank()) {
                        AsyncImage(model = video.avatarUrl, contentDescription = "打开作者主页", modifier = Modifier.size(24.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                    } else {
                        Box(Modifier.size(24.dp).clip(CircleShape).background(MiuixTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                            Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Profile), contentDescription = "打开作者主页", modifier = Modifier.size(15.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(text = video.author, style = MiuixTheme.textStyles.footnote2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
                Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.LikeSelected), contentDescription = "点赞数", modifier = Modifier.size(15.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                Spacer(Modifier.width(3.dp))
                Text(text = compactCount(video.likes), style = MiuixTheme.textStyles.footnote2)
            }
        }
    }
}

@Composable
private fun DiscoverPage(
    categories: List<DiscoverCategory>,
    loading: Boolean,
    padding: PaddingValues,
    onSelect: (DiscoverCategory) -> Unit,
) {
    if (categories.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            Text(text = if (loading) "正在加载发现内容…" else "发现频道暂不可用", style = MiuixTheme.textStyles.body1)
        }
        return
    }
    androidx.compose.foundation.lazy.LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(categories, key = { it.channel }) { category ->
            Card(modifier = Modifier.fillMaxWidth().clickable { onSelect(category) }, insideMargin = PaddingValues(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (category.image.isNotBlank()) {
                        AsyncImage(model = category.image, contentDescription = null, modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                    }
                    Column(Modifier.weight(1f).padding(start = 11.dp)) {
                        Text(text = category.title, style = MiuixTheme.textStyles.subtitle)
                        Spacer(Modifier.height(3.dp))
                        Text(text = category.subtitle, style = MiuixTheme.textStyles.footnote1, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Video), contentDescription = "打开频道", tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
        }
    }
}

@Composable
private fun MinePage(padding: PaddingValues, onLogin: () -> Unit, onResetDevice: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(padding).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(18.dp)) {
            Text(text = "轻音", style = MiuixTheme.textStyles.title2)
            Spacer(Modifier.height(6.dp))
            Text(text = "抖音精选账号", style = MiuixTheme.textStyles.subtitle)
            Spacer(Modifier.height(6.dp))
            Text(text = "手机号验证码登录", style = MiuixTheme.textStyles.body2.copy(color = MiuixTheme.colorScheme.primary),
                modifier = Modifier.clickable(onClick = onLogin).padding(vertical = 8.dp))
            Text(text = "验证码登录在轻音内完成；也可以打开抖音精选官方应用登录。", style = MiuixTheme.textStyles.footnote1)
        }
        Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(18.dp)) {
            Text(text = "设备与风控", style = MiuixTheme.textStyles.subtitle)
            Spacer(Modifier.height(5.dp))
            Text(text = "频繁出现滑块验证时，可以重置本机设备标识，下次请求会重新注册设备。", style = MiuixTheme.textStyles.body2)
            Text(text = "重置设备标识", style = MiuixTheme.textStyles.body2.copy(color = MiuixTheme.colorScheme.primary),
                modifier = Modifier.clickable(onClick = onResetDevice).padding(vertical = 8.dp))
        }
        Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(18.dp)) {
            Text(text = "观看记录", style = MiuixTheme.textStyles.subtitle)
            Spacer(Modifier.height(5.dp))
            Text(text = "喜欢的视频会保存在这里。", style = MiuixTheme.textStyles.body2)
        }
    }
}

internal fun compactCount(value: Long): String = when {
    value >= 10_000_000 -> "${String.format("%.1f", value / 10_000_000.0).removeSuffix(".0")}千万"
    value >= 10_000 -> "${String.format("%.1f", value / 10_000.0).removeSuffix(".0")}万"
    else -> value.toString()
}

internal fun formatDuration(durationMs: Long): String {
    val seconds = (durationMs / 1000L).coerceAtLeast(0)
    return String.format("%d:%02d", seconds / 60, seconds % 60)
}
