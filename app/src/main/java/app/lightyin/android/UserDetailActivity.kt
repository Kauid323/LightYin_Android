package app.lightyin.android

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.semantics
import coil3.compose.AsyncImage
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.Profile
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import androidx.compose.ui.unit.dp

class UserDetailActivity : ComponentActivity() {
    companion object {
        fun open(context: Context, userId: String, secUserId: String, name: String, avatarUrl: String) {
            context.startActivity(Intent(context, UserDetailActivity::class.java).apply {
                putExtra("user_id", userId)
                putExtra("sec_user_id", secUserId)
                putExtra("name", name)
                putExtra("avatar_url", avatarUrl)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DouyinApi.initialize(this)
        enableEdgeToEdge()
        val userId = intent.getStringExtra("user_id").orEmpty().trim().takeUnless { it == "0" }.orEmpty()
        val secUserId = intent.getStringExtra("sec_user_id").orEmpty().trim()
        val preview = AuthorProfile(
            name = intent.getStringExtra("name").orEmpty().ifBlank { "抖音精选用户" },
            avatarUrl = intent.getStringExtra("avatar_url").orEmpty(),
        )
        setContent {
            MiuixTheme(controller = remember { ThemeController(ColorSchemeMode.System) }) {
                UserDetailPage(userId, secUserId, preview, ::finish)
            }
        }
    }
}

private data class AuthorProfile(
    val name: String,
    val avatarUrl: String,
    val handle: String? = null,
    val verification: String? = null,
    val signature: String? = null,
    val location: String? = null,
    val counts: List<Pair<String, Long>> = emptyList(),
)

private fun JsonObject.fieldText(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }

private fun parseAuthor(root: JsonObject, preview: AuthorProfile): AuthorProfile {
    val user = root.get("user")?.takeIf { it.isJsonObject }?.asJsonObject
    if ((root.fieldText("status_code") ?: "0") != "0" || user == null || user.size() == 0) {
        throw ApiException(root.fieldText("status_msg") ?: "暂时无法获取作者资料")
    }
    val avatar = listOf("avatar_larger", "avatar_medium", "avatar_thumb").firstNotNullOfOrNull { key ->
        user.get(key)?.takeIf { it.isJsonObject }?.asJsonObject?.get("url_list")
            ?.takeIf { it.isJsonArray }?.asJsonArray
            ?.firstOrNull { it.isJsonPrimitive && it.asString.startsWith("https://") }?.asString
    }
    val counts = listOf(
        "获赞" to "total_favorited", "关注" to "following_count",
        "粉丝" to "follower_count", "作品" to "aweme_count",
    ).mapNotNull { (label, key) ->
        user.fieldText(key)?.toLongOrNull()?.takeIf { it >= 0 }?.let { label to it }
    }
    return AuthorProfile(
        name = user.fieldText("nickname") ?: preview.name,
        avatarUrl = avatar ?: preview.avatarUrl,
        handle = user.fieldText("unique_id")?.takeUnless { it == "0" }
            ?: user.fieldText("short_id")?.takeUnless { it == "0" },
        verification = user.fieldText("custom_verify") ?: user.fieldText("enterprise_verify_reason"),
        signature = user.fieldText("signature"),
        location = user.fieldText("ip_location"),
        counts = counts,
    )
}

@Composable
private fun UserDetailPage(userId: String, secUserId: String, preview: AuthorProfile, onBack: () -> Unit) {
    val canRequest = userId.isNotBlank() || secUserId.isNotBlank()
    var profile by remember { mutableStateOf(preview) }
    var loading by remember { mutableStateOf(canRequest) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(userId, secUserId, retry) {
        if (!canRequest) return@LaunchedEffect
        loading = true
        error = null
        try {
            profile = withContext(Dispatchers.IO) {
                parseAuthor(DouyinApi.userProfile(userId, secUserId), preview)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = (e as? ApiException)?.message ?: "作者资料加载失败，请检查网络后重试。"
        } finally {
            loading = false
        }
    }
    val scrollBehavior = MiuixScrollBehavior()
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            SmallTopAppBar(title = "作者详情", scrollBehavior = scrollBehavior, navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Back), contentDescription = "返回")
                }
            })
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = padding,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item {
                Card(
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp),
                    insideMargin = PaddingValues(16.dp),
                ) {
                    AuthorInfo(profile)
                    when {
                        loading -> Box(Modifier.fillMaxWidth().padding(top = 16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(size = 28.dp)
                        }
                        !canRequest -> Text(text = "未提供作者 ID，无法加载详细资料。", modifier = Modifier.padding(top = 16.dp))
                        error != null -> {
                            Text(text = error.orEmpty(), style = MiuixTheme.textStyles.body2, modifier = Modifier.padding(vertical = 12.dp))
                            TextButton(text = "重试", onClick = { retry++ })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthorInfo(profile: AuthorProfile) {
    val secondary = MiuixTheme.textStyles.footnote1.copy(color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(76.dp).clip(CircleShape).background(MiuixTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Profile), contentDescription = null, modifier = Modifier.size(36.dp))
            if (profile.avatarUrl.isNotBlank()) {
                AsyncImage(model = profile.avatarUrl, contentDescription = "作者头像", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = profile.name, style = MiuixTheme.textStyles.title2)
            profile.handle?.let { Text(text = "抖音号：$it", style = secondary) }
            profile.verification?.let { Text(text = it, style = secondary) }
        }
    }
    if (profile.counts.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().padding(top = 20.dp)) {
            profile.counts.forEach { (label, count) ->
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text = compactCount(count), style = MiuixTheme.textStyles.subtitle)
                    Text(text = label, style = secondary)
                }
            }
        }
    }
    profile.signature?.let { Text(text = it, style = MiuixTheme.textStyles.body1, modifier = Modifier.padding(top = 16.dp)) }
    profile.location?.let { Text(text = it, style = secondary, modifier = Modifier.padding(top = 8.dp)) }
}
