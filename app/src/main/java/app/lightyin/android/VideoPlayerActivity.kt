package app.lightyin.android

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import java.io.File
import java.io.IOException

internal fun ComponentActivity.openPlayer(videos: List<VideoItem>, index: Int) {
    if (index !in videos.indices) return
    lifecycleScope.launch {
        val snapshot = try {
            withContext(Dispatchers.IO) {
                val dir = File(cacheDir, "queues").apply { mkdirs() }
                dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86400000L }
                    ?.forEach { it.delete() }
                File.createTempFile("feed", ".json", dir).also { file ->
                    file.bufferedWriter().use { writer -> Gson().toJson(videos, writer) }
                }
            }
        } catch (_: IOException) {
            Toast.makeText(this@openPlayer, "播放列表缓存失败", Toast.LENGTH_SHORT).show()
            return@launch
        }
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            startActivity(Intent(this@openPlayer, VideoPlayerActivity::class.java)
                .putExtra("queue", snapshot.name).putExtra("start", index))
        }
    }
}

class VideoPlayerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DouyinApi.initialize(this)
        enableEdgeToEdge()
        immersive()
        val name = intent.getStringExtra("queue")?.takeIf { it.matches(Regex("feed[A-Za-z0-9]+\\.json")) }
            ?: return finish()
        val file = File(File(cacheDir, "queues"), name)
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                runCatching { file.bufferedReader().use { Gson().fromJson(it, Array<VideoItem>::class.java).toList() } }
                    .getOrDefault(emptyList())
            }
            if (items.isEmpty()) {
                Toast.makeText(this@VideoPlayerActivity, "播放列表已过期，请重新打开", Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }
            val first = intent.getIntExtra("start", 0).coerceIn(items.indices)
            setContent {
                MiuixTheme(controller = remember { ThemeController(ColorSchemeMode.Dark) }) {
                    VerticalFeed(items, first, ::finish)
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    private fun immersive() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun VerticalFeed(videos: List<VideoItem>, first: Int, back: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val pager = rememberPagerState(initialPage = first) { videos.size }
    val active = pager.settledPage
    val video = videos[active]
    val player = remember {
        ExoPlayer.Builder(context.applicationContext).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
        }
    }
    var foreground by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var muted by rememberSaveable { mutableStateOf(false) }
    var paused by rememberSaveable(video.id) { mutableStateOf(false) }
    var position by rememberSaveable(video.id) { mutableLongStateOf(0L) }
    var length by remember(video.id) { mutableLongStateOf(0L) }
    var firstFrame by remember(video.id) { mutableStateOf(false) }
    var buffering by remember(video.id) { mutableStateOf(true) }
    var failed by remember(video.id) { mutableStateOf(false) }
    var retry by remember(video.id) { mutableIntStateOf(0) }
    var commentsShown by remember(video.id) { mutableStateOf(false) }
    DisposableEffect(player, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> foreground = true
                Lifecycle.Event.ON_PAUSE -> { foreground = false; player.pause() }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); player.release() }
    }
    DisposableEffect(video.id, retry) {
        failed = false
        firstFrame = false
        buffering = true
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                buffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) length = player.duration.coerceAtLeast(0L)
            }
            override fun onPlayerError(error: PlaybackException) { failed = true; buffering = false }
            override fun onRenderedFirstFrame() { firstFrame = true }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY ||
                        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)) paused = true
            }
        }
        player.addListener(listener)
        player.setMediaItem(MediaItem.Builder().setMediaId(video.id).setUri(video.playUrl).build(), position)
        player.prepare()
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(muted) { player.volume = if (muted) 0f else 1f }
    LaunchedEffect(video.id, foreground, paused, retry) {
        player.playWhenReady = foreground && !paused
        if (foreground) while (true) {
            position = player.currentPosition.coerceAtLeast(0L)
            delay(300)
        }
    }
    Scaffold(containerColor = Color.Black, contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)) { safe ->
        VerticalPager(state = pager, modifier = Modifier.fillMaxSize(), key = { videos[it].id }) { page ->
            val item = videos[page]
            val current = page == active
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                if (current) {
                    AndroidView(factory = { ctx -> PlayerView(ctx).apply {
                        useController = false
                        isFocusable = false
                        isClickable = true
                        setOnClickListener { paused = !paused }
                    } }, modifier = Modifier.fillMaxSize(), onRelease = { it.player = null }, update = {
                        it.player = player
                        it.keepScreenOn = foreground && !paused && !failed
                        it.setOnClickListener { paused = !paused }
                    })
                }
                if ((!current || !firstFrame) && item.coverUrl.isNotBlank()) {
                    AsyncImage(item.coverUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                }
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                    0f to Color.Black.copy(.52f), .19f to Color.Transparent,
                    .55f to Color.Transparent, 1f to Color.Black.copy(.88f),
                )))
                if (current) {
                    AnimatedContent(
                        targetState = when { failed -> 2; buffering -> 3; paused -> 1; else -> 0 },
                        transitionSpec = {
                            (fadeIn(tween(160)) + scaleIn(initialScale = .82f, animationSpec = spring())) togetherWith
                                (fadeOut(tween(120)) + scaleOut(targetScale = .88f, animationSpec = tween(120)))
                        },
                        label = "player-state-transition",
                    ) { state ->
                        when (state) {
                            2 -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("视频加载失败", color = Color.White, style = MiuixTheme.textStyles.body1)
                                TextButton(text = "重新播放", onClick = { paused = false; retry++ })
                            }
                            3 -> CircularProgressIndicator(size = 36.dp)
                            1 -> IconButton(onClick = { paused = false }, minWidth = 68.dp, minHeight = 68.dp,
                                cornerRadius = 34.dp, backgroundColor = Color.Black.copy(.34f)) {
                                Glyph(MiuixIcons.Symbol.Play, "继续播放", Modifier.size(36.dp))
                            }
                            else -> if (!failed && !buffering) IconButton(onClick = { paused = true }, minWidth = 44.dp, minHeight = 44.dp,
                                cornerRadius = 22.dp, backgroundColor = Color.Black.copy(.18f)) {
                                Glyph(MiuixIcons.Symbol.Pause, "暂停播放", Modifier.size(22.dp))
                            }
                        }
                    }
                }
                Box(Modifier.fillMaxSize().padding(safe).padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = back) { Glyph(MiuixIcons.Symbol.Back, "返回列表") }
                        Spacer(Modifier.weight(1f))
                        Text("${page + 1} / ${videos.size}", color = Color.White, style = MiuixTheme.textStyles.footnote1,
                            modifier = Modifier.background(Color.Black.copy(.28f), CircleShape).padding(horizontal = 12.dp, vertical = 5.dp))
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { muted = !muted }) {
                            Glyph(if (muted) MiuixIcons.Symbol.VolumeOff else MiuixIcons.Symbol.VolumeUp,
                                if (muted) "打开声音" else "静音")
                        }
                    }
                    VideoActions(item, Modifier.align(Alignment.BottomEnd).padding(bottom = 62.dp)) {
                        if (current) commentsShown = true
                    }
                    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 4.dp)) {
                        AuthorLink(item.userId, item.secUserId, item.author, item.avatarUrl,
                            showName = true, modifier = Modifier.padding(end = 64.dp))
                        Text(item.title, modifier = Modifier.padding(end = 64.dp, top = 8.dp, bottom = 6.dp),
                            style = MiuixTheme.textStyles.body1, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Timeline(if (current) position else 0L, if (current) length else item.durationMs, current && !failed) {
                            position = it
                            player.seekTo(it)
                        }
                    }
                }
            }
        }
        key(video.id) {
            CommentSheet(video, commentsShown, foreground) { commentsShown = false }
        }
    }
}

@Composable
private fun AuthorLink(
    userId: String?, secUserId: String?, name: String, avatarUrl: String,
    showName: Boolean, modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var imageFailed by remember(avatarUrl) { mutableStateOf(false) }
    val link = if (userId.isNullOrBlank() && secUserId.isNullOrBlank()) Modifier else {
        Modifier.clickable(role = Role.Button, onClickLabel = "查看${name}的主页") {
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                UserDetailActivity.open(context, userId.orEmpty(), secUserId.orEmpty(), name, avatarUrl)
            }
        }
    }
    Row(modifier.then(link).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        val avatar = Modifier.size(if (showName) 34.dp else 40.dp).clip(CircleShape)
        val description = if (showName) null else "${name}的头像"
        if (avatarUrl.isNotBlank() && !imageFailed) {
            AsyncImage(avatarUrl, description, avatar, contentScale = ContentScale.Crop, onError = { imageFailed = true })
        } else Glyph(MiuixIcons.Symbol.Profile, description, avatar)
        if (showName) {
            Spacer(Modifier.width(10.dp))
            Text(name, color = Color.White, style = MiuixTheme.textStyles.subtitle.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CommentSheet(video: VideoItem, shown: Boolean, foreground: Boolean, dismiss: () -> Unit) {
    val listState = rememberLazyListState()
    val inForeground by rememberUpdatedState(foreground)
    var page by remember { mutableStateOf<CommentPage?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    // 每个游标只发起一次请求；从主页返回时继续监听，不重新请求已加载的页面。
    LaunchedEffect(video.id, shown, page?.cursor, error) {
        if (!shown || error != null) return@LaunchedEffect
        val previous = page
        if (previous != null && !previous.hasMore) return@LaunchedEffect
        val existing = previous?.comments.orEmpty()
        val cursor = previous?.cursor ?: 0L
        snapshotFlow {
            val layout = listState.layoutInfo
            inForeground && (previous == null ||
                (layout.totalItemsCount == existing.size + 1 &&
                    (layout.visibleItemsInfo.lastOrNull()?.index ?: -1) >= (existing.size - 3).coerceAtLeast(0)))
        }.first { it }
        try {
            val next = DouyinApi.comments(video.id, cursor, fromWeb = previous?.fromWeb ?: false)
            ensureActive()
            val merged = (existing + next.comments).distinctBy { it.id }
            page = next.copy(comments = merged, total = next.total ?: previous?.total,
                hasMore = next.hasMore && next.cursor > cursor && merged.size > existing.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ensureActive()
            error = (e as? ApiException)?.message ?: "评论加载失败，请检查网络。"
        }
    }

    val total = page?.total ?: video.comments
    OverlayBottomSheet(
        title = if (total > 0) "评论 · ${compactCount(total)}" else "评论",
        show = shown,
        onDismissRequest = dismiss,
        endAction = { IconButton(onClick = dismiss) { Glyph(MiuixIcons.Symbol.Close1, "关闭评论") } },
    ) {
        val result = page
        val failure = error
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 480.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            items(result?.comments.orEmpty(), key = { "comment:${it.id}" }, contentType = { "comment" }) { comment ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AuthorLink(comment.userId, comment.secUserId, comment.author, comment.avatarUrl, showName = false)
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(comment.author, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            if (comment.likes > 0) Text("♡ ${compactCount(comment.likes)}", style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        }
                        Text(comment.text, modifier = Modifier.padding(top = 4.dp), style = MiuixTheme.textStyles.body1)
                    }
                }
            }
            item(key = "footer", contentType = "footer") {
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    when {
                        failure != null -> {
                            Text(failure, style = MiuixTheme.textStyles.body2)
                            TextButton(text = "重试", onClick = { error = null })
                        }
                        result == null || result.hasMore -> CircularProgressIndicator(size = 30.dp)
                        result.comments.isEmpty() -> Text("还没有评论", style = MiuixTheme.textStyles.body1)
                        else -> Text(
                            result.note ?: "没有更多评论了",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Glyph(symbol: VariableSymbol, label: String?, modifier: Modifier = Modifier.size(24.dp), tint: Color = Color.White) {
    Icon(painter = rememberSymbolPainter(symbol), contentDescription = label, modifier = modifier, tint = tint)
}

@Composable
private fun VideoActions(item: VideoItem, modifier: Modifier, onComments: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("local_video_actions", Context.MODE_PRIVATE) }
    var liked by remember(item.id) { mutableStateOf(prefs.getBoolean("like:${item.id}", false)) }
    var saved by remember(item.id) { mutableStateOf(prefs.contains("save:${item.id}")) }
    val likeScale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (liked) 1.16f else 1f,
        animationSpec = spring(dampingRatio = .48f, stiffness = 420f),
        label = "like-action-scale",
    )
    Column(modifier.width(56.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Action(MiuixIcons.Symbol.LikeSelected, compactCount(item.likes + if (liked) 1L else 0L),
            if (liked) "取消本机喜欢" else "本机喜欢", if (liked) Color(0xFFFF526E) else Color.White,
            iconModifier = Modifier.size(29.dp).graphicsLayer { scaleX = likeScale; scaleY = likeScale }) {
            liked = !liked
            prefs.edit().putBoolean("like:${item.id}", liked).apply()
        }
        Action(MiuixIcons.Symbol.Messages, compactCount(item.comments), "查看评论", click = onComments)
        Action(if (saved) MiuixIcons.Symbol.FavoritesFill else MiuixIcons.Symbol.Favorites,
            if (saved) "已收藏" else "收藏", "本机收藏", if (saved) Color(0xFFFFCF57) else Color.White) {
            saved = !saved
            prefs.edit().apply {
                if (saved) putString("save:${item.id}", Gson().toJson(item)) else remove("save:${item.id}")
            }.apply()
        }
        Action(MiuixIcons.Symbol.Share, "分享", "分享作品") {
            val message = listOf(item.title, item.pageUrl).filter(String::isNotBlank).joinToString("\n")
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"; putExtra(Intent.EXTRA_TEXT, message)
            }, "分享作品"))
        }
    }
}

@Composable
private fun Action(
    icon: VariableSymbol,
    label: String,
    description: String,
    tint: Color = Color.White,
    iconModifier: Modifier = Modifier.size(29.dp),
    click: () -> Unit,
) {
    IconButton(onClick = click, minHeight = 56.dp, minWidth = 52.dp) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Glyph(icon, description, iconModifier, tint)
            Text(label, color = Color.White, style = MiuixTheme.textStyles.footnote2, maxLines = 1)
        }
    }
}

@Composable
private fun Timeline(position: Long, length: Long, active: Boolean, seek: (Long) -> Unit) {
    var drag by remember(active, length) { mutableStateOf<Float?>(null) }
    val fraction = drag ?: if (length > 0) (position.toFloat() / length).coerceIn(0f, 1f) else 0f
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(formatDuration(drag?.let { (it * length).toLong() } ?: position), color = Color.White, style = MiuixTheme.textStyles.footnote2)
        Slider(value = fraction, onValueChange = { drag = it }, enabled = active && length > 0,
            modifier = Modifier.weight(1f).semantics { contentDescription = "播放进度" }, height = 14.dp,
            colors = SliderDefaults.sliderColors(foregroundColor = Color.White.copy(.91f), backgroundColor = Color.White.copy(.25f), thumbColor = Color.White),
            onValueChangeFinished = { drag?.let { seek((length * it).toLong()) }; drag = null })
        Text(formatDuration(length), color = Color.White, style = MiuixTheme.textStyles.footnote2)
    }
}
