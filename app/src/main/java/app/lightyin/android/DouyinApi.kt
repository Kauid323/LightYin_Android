package app.lightyin.android

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import android.os.Build
import android.content.Context
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import java.util.zip.GZIPInputStream

data class VideoItem(
    val id: String,
    val title: String,
    val author: String,
    val coverUrl: String,
    val avatarUrl: String,
    val durationMs: Long,
    val likes: Long,
    val comments: Long,
    val playUrl: String,
    val aspectRatio: Float = 0.78f,
    val pageUrl: String = "",
)

data class FeedResult(val videos: List<VideoItem>, val message: String? = null)

data class DiscoverCategory(val title: String, val channel: String, val subtitle: String, val image: String)

object DouyinApi {
    private const val HOST = "api5-normal-c.amemv.com"
    private const val COMMON_UA = "okhttp/3.12.13"
    @Volatile private var appContext: Context? = null

    fun initialize(context: Context) { appContext = context.applicationContext }

    private fun deviceIdentity(): Pair<String, String> {
        val context = appContext ?: error("设备信息尚未初始化")
        return DeviceRegistration.getOrRegister(context)
    }

    suspend fun homeFeed(documentary: Boolean = false): FeedResult = if (documentary) {
        val params = commonParams().apply {
            put("category_name", "纪录片")
            put("pull_type", "0")
            put("client_extra", "{}")
        }
        val root = parseRoot(get("$HOST/yumme/v1/lvideo/channel/", params))
        val source = root.array("feed_items").ifEmpty { root.array("items") }
            .ifEmpty { root.obj("data")?.array("items").orEmpty() }
        val videos = source.mapNotNull { item ->
            val obj = if (item.isJsonObject && item.asJsonObject.has("video")) item.asJsonObject.get("video") else item
            toVideo(obj)
        }
        FeedResult(videos, if (videos.isEmpty()) root.string("status_msg") ?: "纪录片频道暂时没有内容。" else null)
    } else {
        requestFeed(path = "/yumme/v2/feed/", channel = "dual_col_feed", host = HOST)
    }

    suspend fun followingFeed(): FeedResult = requestFeed(
        path = "/yumme/v2/follow/feed/",
        channel = "dual_col_feed",
        host = HOST,
    )

    suspend fun categoryFeed(channel: String): FeedResult = requestFeed(
        path = "/yumme/v2/feed/",
        channel = channel,
        host = HOST,
    )

    suspend fun discoverCategories(): List<DiscoverCategory> {
        val params = commonParams().apply { put("place_holder", "0") }
        val body = get("$HOST/yumme/v1/base/kingkong/list/", params)
        val root = parseRoot(body)
        return root.array("king_kong_list").mapNotNull { e ->
            val o = e.asJsonObject
            val channel = o.string("channel_name") ?: return@mapNotNull null
            DiscoverCategory(
                title = o.string("title") ?: channel,
                channel = channel,
                subtitle = o.string("subtitle").orEmpty(),
                image = o.string("hero_image") ?: o.string("icon").orEmpty(),
            )
        }
    }

    suspend fun search(keyword: String): FeedResult {
        val params = commonParams().apply {
            put("keyword", keyword)
            put("count", "20")
            put("cursor", "0")
            put("search_source", "normal_search")
            put("type", "0")
            put("enter_from", "search_result")
            put("enable_history", "1")
        }
        val body = get("$HOST/yumme/v2/search/homepage/", params)
        val root = parseRoot(body)
        if (root.int("status_code") == 2483) {
            return FeedResult(emptyList(), "搜索需要抖音精选登录态。推荐与关注流仍可浏览。")
        }
        val items = root.array("items").mapNotNull { toVideo(it) }
        return FeedResult(items, if (items.isEmpty()) "没有找到相关视频" else null)
    }

    private suspend fun requestFeed(path: String, channel: String, host: String): FeedResult {
        val params = commonParams().apply {
            put("channel_name", channel)
            put("pull_type", "0")
            put("max_cursor", "0")
            put("min_cursor", "0")
            put("count", "20")
            put("refresh_index", "1")
        }
        val body = get("$host$path", params)
        val root = parseRoot(body)
        if (root.int("status_code") == 2483) {
            return FeedResult(emptyList(), root.string("status_msg") ?: "当前内容需要登录")
        }
        val source = root.array("feed_items").ifEmpty { root.array("aweme_list") }
        val items = source.mapNotNull { e ->
            val obj = if (e.isJsonObject && e.asJsonObject.has("video")) e.asJsonObject.get("video") else e
            toVideo(obj)
        }.distinctBy { it.id }
        if (items.isEmpty()) {
            val status = root.string("status_msg")
            val msg = when {
                root.int("status_code") == 0 && status.isNullOrBlank() -> "暂时没有视频，向下拉动刷新试试。"
                !status.isNullOrBlank() -> status
                else -> "接口暂时没有返回内容，请稍后重试。"
            }
            return FeedResult(emptyList(), msg)
        }
        return FeedResult(items)
    }

    private suspend fun get(baseUrl: String, params: LinkedHashMap<String, String>): String =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val host = baseUrl.substringBefore('/')
            val path = "/" + baseUrl.substringAfter('/', "")
            val (deviceId, iid) = deviceIdentity()
            val context = appContext ?: error("设备信息尚未初始化")
            params["device_id"] = deviceId
            params["iid"] = iid
            val identity = context.getSharedPreferences("device_identity", Context.MODE_PRIVATE)
            params["openudid"] = identity.getString("openudid", "").orEmpty()
            val query = params.entries.joinToString("&") { (k, v) -> "${encode(k)}=${encode(v)}" }
            val url = URL("https://$host$path?$query")
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 20_000
            connection.readTimeout = 25_000
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", COMMON_UA)
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Accept-Encoding", "gzip")
            connection.setRequestProperty("x-tt-dt", identity.getString("device_token", "").orEmpty())
            DouyinSigner.headers(path, query, deviceId = deviceId, iid = iid, versionName = "26.3.6", deviceType = Build.MODEL)
                .forEach(connection::setRequestProperty)
            try {
                val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
                val bytes = stream?.use { input ->
                    val source = if (connection.contentEncoding.equals("gzip", true)) GZIPInputStream(input) else input
                    source.use { it.readBytes() }
                } ?: ByteArray(0)
                val body = bytes.toString(Charsets.UTF_8)
                if (body.isBlank() && connection.getHeaderField("X-Vc-Bdturing-Parameters") != null) {
                    throw ApiException("抖音精选返回滑块验证，请稍后重试或使用官方客户端登录。")
                }
                body
            } finally {
                connection.disconnect()
            }
        }

    private fun commonParams(): LinkedHashMap<String, String> {
        val context = appContext ?: error("设备信息尚未初始化")
        val display = context.resources.displayMetrics
        return linkedMapOf(
            "device_platform" to "android", "aid" to "392139", "app_name" to "aweme",
            "version_code" to "260306", "version_name" to "26.3.6", "channel" to "update",
            "device_type" to Build.MODEL, "os_version" to Build.VERSION.RELEASE,
            "os_api" to Build.VERSION.SDK_INT.toString(),
            "resolution" to "${display.widthPixels}*${display.heightPixels}", "dpi" to display.densityDpi.toString(),
            "language" to java.util.Locale.getDefault().language,
            "region" to java.util.Locale.getDefault().country.ifBlank { "CN" },
            "tz_name" to java.util.TimeZone.getDefault().id,
            "_rticket" to System.currentTimeMillis().toString(),
        )
    }

    private fun toVideo(element: JsonElement): VideoItem? {
        if (!element.isJsonObject) return null
        val o = element.asJsonObject
        val video = o.obj("video") ?: return null
        val author = o.obj("author")
        val stats = o.obj("statistics")
        val id = o.string("aweme_id") ?: return null
        return VideoItem(
            id = id,
            title = o.string("desc").orEmpty().ifBlank { "（无标题）" },
            author = author?.string("nickname").orEmpty().ifBlank { "抖音精选用户" },
            coverUrl = video.obj("cover")?.firstUrl().orEmpty(),
            avatarUrl = author?.obj("avatar_thumb")?.firstUrl()
                ?: author?.obj("avatar_larger")?.firstUrl().orEmpty(),
            durationMs = video.long("duration") ?: 0L,
            likes = stats?.long("digg_count") ?: 0L,
            comments = stats?.long("comment_count") ?: 0L,
            playUrl = video.obj("play_addr")?.firstUrl().orEmpty(),
            aspectRatio = ((video.int("width") ?: 9).toFloat() /
                (video.int("height") ?: 16).coerceAtLeast(1)).coerceIn(0.4f, 1.8f),
            pageUrl = "https://www.iesdouyin.com/share/video/$id/",
        )
    }

    private fun parseRoot(body: String): JsonObject = try {
        JsonParser.parseString(body).takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
    } catch (_: Exception) { JsonObject() }

    private fun JsonObject.array(key: String): List<JsonElement> = get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.toList().orEmpty()
    private fun JsonObject.obj(key: String): JsonObject? = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.string(key: String): String? = get(key)?.takeUnless { it.isJsonNull }?.let { runCatching { it.asString }.getOrNull() }
    private fun JsonObject.long(key: String): Long? = get(key)?.takeUnless { it.isJsonNull }?.let { runCatching { it.asLong }.getOrNull() }
    private fun JsonObject.int(key: String): Int? = get(key)?.takeUnless { it.isJsonNull }?.let { runCatching { it.asInt }.getOrNull() }
    private fun JsonObject.firstUrl(): String? = getAsJsonArray("url_list")?.firstOrNull()?.takeUnless { it.isJsonNull }?.asString
    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}

class ApiException(message: String, cause: Throwable? = null) : Exception(message, cause)
