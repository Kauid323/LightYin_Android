package app.lightyin.android

import android.content.Context
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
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
    val userId: String = "",
    val secUserId: String = "",
)

data class FeedResult(
    val videos: List<VideoItem>,
    val message: String? = null,
    val cursor: Long = 0L,
    val hasMore: Boolean = false,
)
data class CommentItem(
    val id: String,
    val author: String,
    val text: String,
    val likes: Long,
    val userId: String = "",
    val secUserId: String = "",
    val avatarUrl: String = "",
)
data class CommentPage(
    val comments: List<CommentItem>,
    val total: Long?,
    val cursor: Long,
    val hasMore: Boolean,
    val note: String? = null,
    val fromWeb: Boolean = false,
)

data class DiscoverCategory(val title: String, val channel: String, val subtitle: String, val image: String)

data class PassportResult(
    val ok: Boolean,
    val message: String,
    val retryAfterSeconds: Int = 0,
)

object DouyinApi {
    private const val HOST = "api5-normal-c.amemv.com"
    private const val ACCOUNT_HOST = "aweme.snssdk.com"
    private const val COMMON_UA = "okhttp/3.12.13"
    private const val WEB_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13; Pixel 6) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/116.0.0.0 Mobile Safari/537.36"
    /** Argus 设备型号字段沿用参考实现中可用的固定值，与查询参数里的 device_type 无关。 */
    private const val ARGUS_DEVICE_MODEL = "NX551J"
    private const val PREFS_DEVICE = "device_identity"
    private const val PREFS_SESSION = "account_session"
    private const val PASSPORT_SDK_VERSION = "50336"
    private const val SMS_TYPE_LOGIN = 24
    private const val SEND_CODE_PATH = "/passport/mobile/send_code/v1/"
    private const val SMS_LOGIN_PATH = "/passport/mobile/sms_login/"

    @Volatile private var appContext: Context? = null
    private val cookieLock = Any()
    private var cookieCache: Map<String, String>? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    fun isLoggedIn(): Boolean {
        val prefs = appContext?.getSharedPreferences(PREFS_SESSION, Context.MODE_PRIVATE) ?: return false
        if (!prefs.getBoolean("logged_in", false)) return false
        val cookies = loadCookies()
        return !cookies["sessionid"].isNullOrBlank() || !cookies["sid_tt"].isNullOrBlank() ||
            !cookies["sessionid_ss"].isNullOrBlank()
    }

    /** 清空本地设备标识，下次请求会用新的随机 openudid 重新注册。 */
    fun resetDeviceIdentity() {
        val context = appContext ?: return
        DeviceRegistration.reset(context)
    }

    fun logout() {
        val prefs = appContext?.getSharedPreferences(PREFS_SESSION, Context.MODE_PRIVATE) ?: return
        prefs.edit().clear().apply()
        synchronized(cookieLock) { cookieCache = emptyMap() }
    }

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
        homeFeedPage(refreshIndex = 1)
    }

    suspend fun homeFeedPage(refreshIndex: Int, maxCursor: Long = 0L): FeedResult =
        requestFeed(path = "/yumme/v2/feed/", channel = "dual_col_feed", host = HOST,
            refreshIndex = refreshIndex, maxCursor = maxCursor)

    suspend fun comments(awemeId: String, cursor: Long = 0L, count: Int = 20, fromWeb: Boolean = false): CommentPage {
        if (fromWeb) return webComments(awemeId, cursor)
        return try {
            mobileComments(awemeId, cursor, count)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (cursor > 0L) throw e
            // App 的评论接口被风控时（空响应 + 滑块），退回到无需签名的公开网页接口，
            // 至少能展示前 10 条热门评论，而不是整个评论区都不可用。
            try {
                webComments(awemeId, cursor)
            } catch (fallback: Exception) {
                if (e is ApiException) throw e else throw fallback
            }
        }
    }

    private suspend fun mobileComments(awemeId: String, cursor: Long, count: Int): CommentPage {
        val params = commonParams().apply {
            put("aweme_id", awemeId)
            put("cursor", cursor.toString())
            put("count", count.toString())
        }
        val root = parseRoot(get("$HOST/yumme/v2/comment/list/", params))
        if ((root.int("status_code") ?: 0) != 0 || (!root.has("comments") && root.long("total") != 0L)) {
            throw ApiException(root.string("status_msg")?.takeIf { it.isNotBlank() } ?: "评论加载失败")
        }
        val comments = root.array("comments").mapIndexedNotNull { index, element ->
            if (!element.isJsonObject) return@mapIndexedNotNull null
            val item = element.asJsonObject
            val user = item.obj("user")
            val text = item.string("text")?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
            CommentItem(
                id = item.string("cid")?.takeIf { it.isNotBlank() } ?: "$awemeId:$cursor:$index",
                author = user?.string("nickname") ?: "抖音精选用户",
                text = text,
                likes = item.long("digg_count") ?: 0L,
                userId = user?.string("uid").orEmpty(),
                secUserId = user?.string("sec_uid").orEmpty(),
                avatarUrl = user?.obj("avatar_thumb")?.firstUrl()
                    ?: user?.obj("avatar_medium")?.firstUrl().orEmpty(),
            )
        }.distinctBy { it.id }
        val next = root.long("cursor") ?: 0L
        return CommentPage(comments, root.long("total"), next,
            root.hasMore(default = false) && next != 0L && next != cursor && comments.isNotEmpty())
    }

    /**
     * 抖音公开网页评论接口。只支持第一页，最多返回 10 条；不参与 App 接口的风控冷却。
     */
    private suspend fun webComments(awemeId: String, cursor: Long): CommentPage = withContext(Dispatchers.IO) {
        if (cursor > 0L) return@withContext CommentPage(emptyList(), null, cursor, hasMore = false)
        val query = encodeQuery(linkedMapOf(
            "aweme_id" to awemeId,
            "cursor" to "0",
            "count" to "20",
        ))
        val connection = URL("https://www.iesdouyin.com/web/api/v2/comment/list/?$query")
            .openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 25_000
        connection.requestMethod = "GET"
        connection.setRequestProperty("User-Agent", WEB_USER_AGENT)
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Accept-Encoding", "gzip")
        connection.setRequestProperty("Referer", "https://www.douyin.com/")
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val raw = input.readBytes()
                if (connection.contentEncoding.equals("gzip", true) ||
                    (raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte())
                ) GZIPInputStream(raw.inputStream()).use { it.readBytes() } else raw
            } ?: ByteArray(0)
            if (status !in 200..299 || bytes.isEmpty()) {
                throw ApiException("评论加载失败，请稍后再试。")
            }
            val root = parseRoot(bytes.toString(Charsets.UTF_8))
            val comments = root.array("comments").mapIndexedNotNull { index, element ->
                if (!element.isJsonObject) return@mapIndexedNotNull null
                val item = element.asJsonObject
                val text = item.string("text")?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
                CommentItem(
                    id = item.string("cid")?.takeIf { it.isNotBlank() } ?: "$awemeId:web:$index",
                    author = item.obj("user")?.string("nickname")?.takeIf { it.isNotBlank() } ?: "抖音用户",
                    text = text,
                    likes = item.long("digg_count") ?: 0L,
                    userId = item.obj("user")?.string("uid").orEmpty(),
                    secUserId = item.obj("user")?.string("sec_uid").orEmpty(),
                    avatarUrl = item.obj("user")?.obj("avatar_thumb")?.firstUrl()
                        ?: item.obj("user")?.obj("avatar_medium")?.firstUrl().orEmpty(),
                )
            }.distinctBy { it.id }
            CommentPage(comments, null, 0L, hasMore = false,
                note = if (comments.isNotEmpty()) "当前展示公开评论接口的评论。" else null, fromWeb = true)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * 用抖音精选 App 的通行证接口发送登录短信验证码。
     * 返回结果而不是抛异常，便于界面直接展示失败原因和冷却时间。
     */
    suspend fun sendSmsCode(mobile: String): PassportResult {
        val phone = mobile.trim()
        if (!isValidMobile(phone)) return PassportResult(false, "请输入正确的 11 位手机号。")
        return try {
            val params = passportQueryParams()
            val form = linkedMapOf(
                "mobile" to PassportCrypto.encode(phone),
                "type" to PassportCrypto.encodeSmsType(SMS_TYPE_LOGIN),
                "unbind_exist" to PassportCrypto.encode("1"),
                "mix_mode" to "1",
                "auto_read" to "0",
            )
            val response = execute(ACCOUNT_HOST + SEND_CODE_PATH, params,
                method = "POST", form = form, account = true)
            parsePassportResult(response.body, successMessage = "验证码已发送，请查收短信。")
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            PassportResult(false, e.message ?: "发送失败，请稍后再试。", e.retryAfterSeconds)
        } catch (e: Exception) {
            PassportResult(false, "发送失败：${e.message ?: "请检查网络连接"}")
        }
    }

    /** 发送短信验证码后，用 6 位验证码走 /passport/mobile/sms_login/ 登录并保存会话 Cookie。 */
    suspend fun loginByCode(mobile: String, code: String): PassportResult {
        val phone = mobile.trim()
        val smsCode = code.trim()
        if (!isValidMobile(phone)) return PassportResult(false, "请输入正确的 11 位手机号。")
        if (smsCode.isBlank()) return PassportResult(false, "请输入短信验证码。")
        return try {
            val params = passportQueryParams()
            val form = linkedMapOf(
                "mobile" to PassportCrypto.encode(phone),
                "code" to PassportCrypto.encode(smsCode),
                "mix_mode" to "1",
            )
            val response = execute(ACCOUNT_HOST + SMS_LOGIN_PATH, params,
                method = "POST", form = form, account = true)
            val result = parsePassportResult(response.body, successMessage = "登录成功。")
            if (result.ok) {
                val cookies = loadCookies()
                if (cookies["sessionid"].isNullOrBlank() && cookies["sid_tt"].isNullOrBlank() &&
                    cookies["sessionid_ss"].isNullOrBlank()
                ) {
                    return PassportResult(false, "抖音未返回登录会话，登录可能未完成，请重试。")
                }
                saveLoggedIn(phone)
            }
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            PassportResult(false, e.message ?: "登录失败，请稍后再试。", e.retryAfterSeconds)
        } catch (e: Exception) {
            PassportResult(false, "登录失败：${e.message ?: "请检查网络连接"}")
        }
    }

    private fun passportQueryParams(): LinkedHashMap<String, String> = commonParams().apply {
        put("account_sdk_source", "app")
        put("passport-sdk-version", PASSPORT_SDK_VERSION)
        put("multi_login", "1")
    }

    private fun isValidMobile(mobile: String): Boolean =
        mobile.length == 11 && mobile.startsWith("1") && mobile.all { it.isDigit() }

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
            put("enter_from", "homepage_hot")
            put("offset", "0")
            put("search_source", "homepage_hot")
            put("filter_selected", "0")
            put("search_id", "0")
            put("query_correct_type", "1")
            put("is_filter_search", "0")
            put("is_pull_refresh", "0")
            put("count", "20")
        }
        val body = get("tsearch.amemv.com/yumme/v2/search/", params)
        val root = parseRoot(body)
        val statusCode = root.int("status_code") ?: 0
        if (statusCode != 0 || root.size() == 0) {
            val fallback = if (statusCode == 2483) "搜索暂时需要抖音登录态。" else "搜索服务暂时不可用，请稍后重试。"
            throw ApiException(root.string("status_msg")?.takeIf { it.isNotBlank() } ?: fallback)
        }
        val items = root.array("data").mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val result = element.asJsonObject
            val aweme = result.obj("aweme_info") ?: result.obj("aweme") ?: result
            toVideo(aweme)
        }.distinctBy { it.id }
        return FeedResult(items, if (items.isEmpty()) "没有找到相关视频" else null,
            cursor = root.long("cursor") ?: 0L,
            hasMore = root.hasMore(default = false) && items.isNotEmpty())
    }

    suspend fun userProfile(userId: String, secUserId: String): JsonObject {
        val params = commonParams().apply {
            if (userId.isNotBlank()) put("user_id", userId)
            if (secUserId.isNotBlank()) put("sec_user_id", secUserId)
            put("is_cold_start", "0")
            put("is_after_login", "0")
            put("from", "0")
            put("auto_landing_tab", "0")
            put("scene", "9")
        }
        val root = parseRoot(get("$HOST/yumme/v1/user/profile/other/", params))
        if ((root.int("status_code") ?: 0) != 0 || root.obj("user") == null) {
            throw ApiException(root.string("status_msg")?.takeIf { it.isNotBlank() } ?: "作者资料加载失败")
        }
        return root
    }

    private suspend fun requestFeed(path: String, channel: String, host: String,
                                    refreshIndex: Int = 1, maxCursor: Long = 0L): FeedResult {
        val params = commonParams().apply {
            put("channel_name", channel)
            put("pull_type", "0")
            put("max_cursor", maxCursor.toString())
            put("min_cursor", "0")
            put("count", "20")
            put("refresh_index", refreshIndex.toString())
        }
        val body = get("$host$path", params)
        val root = parseRoot(body)
        val statusCode = root.int("status_code") ?: 0
        if (statusCode != 0 || root.size() == 0) {
            val fallback = if (statusCode == 2483) "当前内容需要登录" else "视频加载失败，请稍后重试。"
            throw ApiException(root.string("status_msg")?.takeIf { it.isNotBlank() } ?: fallback)
        }
        val source = root.array("feed_items").ifEmpty { root.array("aweme_list") }
        val items = source.mapNotNull { e ->
            if (!e.isJsonObject) return@mapNotNull null
            val item = e.asJsonObject
            toVideo(if (item.has("aweme_id")) item else item.obj("video") ?: return@mapNotNull null)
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
        return FeedResult(items, cursor = root.long("max_cursor") ?: 0L,
            hasMore = root.hasMore(default = true))
    }

    private suspend fun get(baseUrl: String, params: LinkedHashMap<String, String>): String =
        execute(baseUrl, params).body

    private data class HttpResult(val body: String, val headers: Map<String, List<String>>)

    /** 所有接口统一的请求入口：设备身份、Cookie、签名和服务端错误处理都在这里。 */
    private suspend fun execute(
        baseUrl: String,
        params: LinkedHashMap<String, String>,
        method: String = "GET",
        form: Map<String, String>? = null,
        sign: Boolean = true,
        extraHeaders: Map<String, String> = emptyMap(),
        account: Boolean = false,
    ): HttpResult = withContext(Dispatchers.IO) {
        val context = appContext ?: error("设备信息尚未初始化")
        val host = baseUrl.substringBefore('/')
        val path = "/" + baseUrl.substringAfter('/', "")
        val identity = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        val (deviceId, iid) = deviceIdentity()
        params["device_id"] = deviceId
        params["iid"] = iid
        params["openudid"] = identity.getString("openudid", "").orEmpty()
        val query = encodeQuery(params)
        val url = URL("https://$host$path?$query")
        val bodyBytes = form?.let { encodeQuery(it).toByteArray(Charsets.UTF_8) }

        val connection = url.openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 25_000
        connection.requestMethod = method
        connection.setRequestProperty("User-Agent", COMMON_UA)
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Accept-Encoding", "gzip")
        val deviceToken = identity.getString("device_token", "").orEmpty()
        if (deviceToken.isNotBlank()) connection.setRequestProperty("x-tt-dt", deviceToken)
        val cookie = cookieHeader()
        if (cookie.isNotBlank()) connection.setRequestProperty("Cookie", cookie)
        if (account) {
            val csrf = cookieFor("passport_csrf_token") ?: cookieFor("passport_csrf_token_default")
            if (!csrf.isNullOrBlank()) connection.setRequestProperty("x-tt-passport-csrf-token", csrf)
        }
        if (sign) {
            DouyinSigner.headers(path, query, body = bodyBytes, deviceId = deviceId, iid = iid,
                versionName = "26.3.6", deviceType = ARGUS_DEVICE_MODEL,
                cookie = cookie.takeIf { it.isNotBlank() })
                .forEach(connection::setRequestProperty)
        }
        extraHeaders.forEach(connection::setRequestProperty)
        if (bodyBytes != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connection.setRequestProperty("Content-Length", bodyBytes.size.toString())
        }
        try {
            if (bodyBytes != null) connection.outputStream.use { it.write(bodyBytes) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val raw = input.readBytes()
                if (connection.contentEncoding.equals("gzip", true) ||
                    (raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte())
                ) GZIPInputStream(raw.inputStream()).use { it.readBytes() } else raw
            } ?: ByteArray(0)
            val headers = connection.headerFields.entries
                .filter { it.key != null && it.value != null }
                .associate { it.key!! to it.value }
            if (account) saveResponseCookies(headers)
            val body = bytes.toString(Charsets.UTF_8)
            if (status !in 200..299) {
                throw ApiException("抖音接口返回 HTTP $status，请稍后再试。")
            }
            HttpResult(body, headers)
        } finally {
            connection.disconnect()
        }
    }

    private fun parsePassportResult(text: String, successMessage: String): PassportResult {
        val root = parseRoot(text.trimStart('\uFEFF'))
        val data = root.obj("data")
        val errorCode = root.int("error_code") ?: data?.int("error_code")
            ?: root.int("status_code") ?: data?.int("status_code")
        val description = listOfNotNull(
            root.string("description"), root.string("message"), root.string("status_msg"), root.string("msg"),
            data?.string("description"), data?.string("message"),
        ).firstOrNull { it.isNotBlank() && !it.equals("success", ignoreCase = true) }
        val verify = nonEmptyVerifyConf(root) ?: nonEmptyVerifyConf(data)
        if (verify == true) {
            return PassportResult(false, "抖音要求完成安全验证（滑块）；轻音暂无法自动通过，请稍后再试。")
        }
        if (errorCode == null &&
            (root.string("message").equals("error", ignoreCase = true) || root.has("error"))
        ) {
            return PassportResult(false, "抖音拒绝了请求，请稍后再试或更新客户端。")
        }
        if (errorCode == 0 || (errorCode == null && root.size() > 0)) {
            return PassportResult(true, successMessage)
        }
        if (errorCode == 7) {
            return PassportResult(false, description ?: "抖音提示访问太频繁，请稍后重试。")
        }
        val message = when (errorCode) {
            2156 -> "系统繁忙（2156），请稍后再试。"
            22 -> "请求参数被抖音拒绝（22），请更新客户端后重试。"
            null -> "抖音返回了无法识别的响应，请稍后再试。"
            else -> description ?: "操作失败（错误码 $errorCode），请稍后再试。"
        }
        return PassportResult(false, message)
    }

    private fun nonEmptyVerifyConf(obj: JsonObject?): Boolean? {
        if (obj == null) return null
        val element = obj.get("verify_center_decision_conf") ?: return null
        if (element.isJsonNull) return null
        if (element.isJsonPrimitive) {
            val value = element.asString.trim()
            return if (value.isNotEmpty() && value != "null" && value != "{}" && value != "0") true else null
        }
        if (element.isJsonObject) return element.asJsonObject.size() > 0
        if (element.isJsonArray) return element.asJsonArray.size() > 0
        return null
    }

    private fun cookieHeader(): String = cookieMap().entries.joinToString("; ") { "${it.key}=${it.value}" }

    private fun cookieFor(name: String): String? = cookieMap()[name]?.takeIf { it.isNotBlank() }

    private fun cookieMap(): Map<String, String> {
        synchronized(cookieLock) {
            cookieCache?.let { return it }
        }
        val prefs = appContext?.getSharedPreferences(PREFS_SESSION, Context.MODE_PRIVATE) ?: return emptyMap()
        val map = linkedMapOf<String, String>()
        val raw = prefs.getString("cookies", null)
        if (!raw.isNullOrBlank()) {
            try {
                val obj = org.json.JSONObject(raw)
                for (rawKey in obj.keys()) {
                    val key = rawKey as? String ?: continue
                    val value = obj.optString(key)
                    if (value.isNotBlank()) map[key] = value
                }
            } catch (_: Exception) {
                // Ignore a corrupt cookie cache; the next login recreates it.
            }
        }
        synchronized(cookieLock) { cookieCache = map }
        return map
    }

    private fun saveResponseCookies(headers: Map<String, List<String>>) {
        val incoming = linkedMapOf<String, String>()
        for ((name, values) in headers) {
            if (!name.equals("Set-Cookie", ignoreCase = true)) continue
            for (value in values) {
                for (part in value.split(',')) {
                    val first = part.substringBefore(';').trim()
                    val separator = first.indexOf('=')
                    if (separator <= 0) continue
                    val cookieName = first.substring(0, separator).trim()
                    val cookieValue = first.substring(separator + 1).trim()
                    if (cookieName.isEmpty() || cookieName.lowercase() in COOKIE_ATTRIBUTES) continue
                    if (cookieValue.isEmpty() || cookieValue.equals("deleted", ignoreCase = true)) continue
                    incoming[cookieName] = cookieValue
                }
            }
        }
        if (incoming.isEmpty()) return
        val map = cookieMap().toMutableMap()
        map.putAll(incoming)
        val prefs = appContext?.getSharedPreferences(PREFS_SESSION, Context.MODE_PRIVATE) ?: return
        val encoded = org.json.JSONObject()
        for ((key, value) in map) encoded.put(key, value)
        prefs.edit().putString("cookies", encoded.toString()).apply()
        synchronized(cookieLock) { cookieCache = map }
    }

    private fun saveLoggedIn(mobile: String) {
        val prefs = appContext?.getSharedPreferences(PREFS_SESSION, Context.MODE_PRIVATE) ?: return
        prefs.edit()
            .putBoolean("logged_in", true)
            .putString("mobile_tail", mobile.takeLast(4))
            .apply()
    }

    private fun loadCookies(): Map<String, String> = cookieMap()

    private fun commonParams(): LinkedHashMap<String, String> {
        // 与 DeviceRegistration 注册时上报的设备画像保持一致（Pixel 6 / Android 13），
        // 避免同一身份在注册接口和业务接口上呈现不同的机型、系统版本而触发风控。
        return linkedMapOf(
            "device_platform" to "android", "aid" to "392139", "app_name" to "aweme",
            "version_code" to "260306", "version_name" to "26.3.6", "channel" to "update",
            "device_type" to "Pixel 6", "os_version" to "13", "os_api" to "33",
            "resolution" to "1080*2400", "dpi" to "420",
            "language" to "zh", "region" to "CN", "tz_name" to "Asia/Shanghai",
            "carrier_region" to "CN", "ac" to "wifi",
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
            aspectRatio = video.ratio() ?: video.obj("cover")?.ratio() ?: 0.78f,
            pageUrl = "https://www.iesdouyin.com/share/video/$id/",
            userId = author?.string("uid").orEmpty(),
            secUserId = author?.string("sec_uid").orEmpty(),
        )
    }

    private fun JsonObject.ratio(): Float? {
        val width = int("width")?.takeIf { it > 0 } ?: return null
        val height = int("height")?.takeIf { it > 0 } ?: return null
        return width.toFloat() / height
    }

    private fun JsonObject.hasMore(default: Boolean): Boolean =
        int("has_more")?.let { it != 0 } ?: string("has_more")?.toBooleanStrictOrNull() ?: default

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

    private fun encodeQuery(params: Map<String, String>): String =
        params.entries.joinToString("&") { (key, value) -> "${encode(key)}=${encode(value)}" }

    private val COOKIE_ATTRIBUTES = setOf(
        "path", "expires", "max-age", "domain", "samesite", "secure", "httponly",
        "priority", "version", "comment", "partitioned",
    )
}

class ApiException(
    message: String,
    cause: Throwable? = null,
    val retryAfterSeconds: Int = 0,
) : Exception(message, cause)
