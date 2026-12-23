package app.lightyin.android

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Registers a per-install identity from this device's real Android properties. */
internal object DeviceRegistration {
    private const val HOST = "https://log.snssdk.com"
    private const val PATH = "/service/2/device_register/"
    private const val PREFS = "device_identity"
    private const val REFRESH_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val RETRY_INTERVAL_MS = 3L * 60L * 1000L
    private const val RETRY_INTERVAL_WITH_CACHE_MS = 10L * 60L * 1000L
    private const val REGISTRATION_PROFILE = "python-reference-pixel6-v1"
    /** 旧版本所有安装共用的 openudid，已被服务端风控，升级后必须换掉。 */
    private const val LEGACY_OPENUDID = "a1b2c3d4e5f60718"
    private const val DEVICE_MODEL = "Pixel 6"
    private const val ARGUS_DEVICE_MODEL = "NX551J"

    /** 清除本机设备标识；下次请求会用新的随机 openudid 重新注册。 */
    @Synchronized
    fun reset(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Synchronized
    fun getOrRegister(context: Context): Pair<String, String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existingId = prefs.getString("device_id", null)
        val existingIid = prefs.getString("install_id", null)
        val existingOpenudid = prefs.getString("openudid", null)
        val lastRegistration = prefs.getLong("last_registration_ms", 0L)
        val now = System.currentTimeMillis()
        val legacyIdentity = existingOpenudid == LEGACY_OPENUDID
        val hasCachedIdentity = !legacyIdentity &&
            !existingId.isNullOrBlank() && !existingIid.isNullOrBlank() &&
            !existingOpenudid.isNullOrBlank() &&
            prefs.getString("registration_profile", null) == REGISTRATION_PROFILE
        if (hasCachedIdentity && now - lastRegistration < REFRESH_INTERVAL_MS) {
            return existingId!! to existingIid!!
        }
        val retryWindow = if (hasCachedIdentity) RETRY_INTERVAL_WITH_CACHE_MS else RETRY_INTERVAL_MS
        if (!legacyIdentity && prefs.getString("last_attempt_profile", null) == REGISTRATION_PROFILE &&
            now - prefs.getLong("last_registration_attempt_ms", 0L) < retryWindow
        ) {
            // 已注册过的设备在刷新失败时优先继续使用缓存身份，避免业务请求彻底不可用。
            if (hasCachedIdentity) return existingId!! to existingIid!!
            error(prefs.getString("last_registration_error", null) ?: "设备注册失败，请稍后重试")
        }

        // 每个安装实例使用独立的 openudid，避免所有安装共用同一设备身份而被一起风控。
        val openudid = existingOpenudid?.takeIf { it.isNotBlank() && it != LEGACY_OPENUDID }
            ?: randomOpenudid()
        prefs.edit().putString("openudid", openudid).apply()
        val nowSeconds = now / 1000L
        val seed = md5Hex(nowSeconds.toString()).take(16)
        val cdid = "01a8b9c0-${seed.substring(0, 4)}-${seed.substring(4, 8)}-${seed.substring(8, 12)}-${seed.substring(12, 16)}1234567890ab"
        val clientudid = "6d${md5Hex("${seed}u")}"
        prefs.edit()
            .putLong("last_registration_attempt_ms", now)
            .putString("last_attempt_profile", REGISTRATION_PROFILE)
            .remove("last_registration_error")
            .apply()

        val queryParams = linkedMapOf(
            "device_platform" to "android", "aid" to "392139", "app_name" to "aweme",
            "version_code" to "260306", "version_name" to "26.3.6", "device_id" to "0", "iid" to "0",
            "openudid" to openudid, "channel" to "update", "device_type" to DEVICE_MODEL,
            "os_version" to "13", "os_api" to "33", "resolution" to "1080*2400", "dpi" to "420",
            "language" to "zh", "region" to "CN", "tz_name" to "Asia/Shanghai",
            "carrier_region" to "CN", "ac" to "wifi",
            "manifest_version_code" to "236", "update_version_code" to "260306", "cdid" to cdid,
            "app_language" to "zh", "app_type" to "normal", "build_number" to "2.3.6",
            "host_abi" to "arm64-v8a", "is_pad" to "0", "ssmix" to "a",
            "ts" to nowSeconds.toString(), "tt_data" to "a", "_rticket" to now.toString(),
        )
        val query = queryParams.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
        val registrationTime = nowSeconds * 1000L
        val header = JSONObject().apply {
            put("display_name", "抖音精选"); put("app_version_minor", "")
            put("update_version_code", 260306); put("manifest_version_code", 236)
            put("aid", "392139"); put("channel", "update"); put("package", "com.ss.android.yumme.video")
            put("app_version", "2.3.6"); put("version_code", "260306"); put("sdk_version", "2.10.1-rc.18-setIntervalThrowable")
            put("sdk_target_version", 30); put("git_hash", ""); put("os", "Android"); put("os_version", "13")
            put("os_api", 33); put("device_model", DEVICE_MODEL); put("device_brand", "google")
            put("device_manufacturer", "Google"); put("cpu_abi", "arm64-v8a")
            put("release_build", ""); put("density_dpi", 420); put("display_density", "xxhdpi")
            put("resolution", "1080*2400"); put("language", "zh"); put("timezone", 8)
            put("access", "wifi"); put("not_request_sender", 1); put("rom", ""); put("rom_version", "")
            put("cdid", cdid); put("sig_hash", ""); put("gaid_limited", 0); put("google_aid", "")
            put("openudid", openudid); put("clientudid", clientudid)
            put("tz_name", "Asia/Shanghai"); put("tz_offset", 28800)
            put("req_id", clientudid); put("device_platform", "android")
            put("custom", JSONObject().put("is_kids_mode", 0).put("filter_warn", 0)
                .put("web_ua", "Mozilla/5.0 (Linux; Android 13; Pixel 6 Build/TQ2A.230505.002; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/116.0.0.0 Mobile Safari/537.36")
                .put("user_period", 0).put("screen_height_dp", 800).put("user_mode", -1)
                .put("apk_last_update_time", registrationTime).put("screen_width_dp", 360))
            put("apk_first_install_time", registrationTime); put("is_system_app", 0); put("sdk_flavor", "global"); put("guest_mode", 0)
        }
        val plain = JSONObject().put("magic_tag", "ss_app_log").put("header", header).put("_gen_time", registrationTime)
            .toString().toByteArray(Charsets.UTF_8)
        val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(plain) } }.toByteArray()
        val body = DouyinSigner.ttEncrypt(zipped)
        val signing = DouyinSigner.headers(
            PATH, query, body, deviceId = "0", iid = "0", versionName = "26.3.6", deviceType = ARGUS_DEVICE_MODEL,
        ).toMutableMap().apply { this["X-SS-REQ-TICKET"] = registrationTime.toString() }
        val connection = URL("$HOST$PATH?$query").openConnection() as HttpURLConnection
        connection.connectTimeout = 20000; connection.readTimeout = 25000; connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/octet-stream;tt-data=a")
        connection.setRequestProperty("log-encode-type", "gzip")
        connection.setRequestProperty("x-tt-request-tag", "t=0;n=1")
        connection.setRequestProperty("sdk-version", "2")
        connection.setRequestProperty("passport-sdk-version", "19")
        connection.setRequestProperty("x-tt-dm-status", "login=0;ct=1;rt=4")
        connection.setRequestProperty("x-vc-bdturing-sdk-version", "2.3.4.cn")
        connection.setRequestProperty("User-Agent", "okhttp/3.12.13")
        connection.setRequestProperty("Accept-Encoding", "gzip")
        signing.forEach(connection::setRequestProperty)
        val (responseCode, response) = try {
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val raw = input.readBytes()
                if (connection.contentEncoding.equals("gzip", true) ||
                    (raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte())
                ) GZIPInputStream(raw.inputStream()).use { it.readBytes() } else raw
            } ?: ByteArray(0)
            val text = bytes.toString(Charsets.UTF_8).trimStart('\uFEFF')
            check(text.isNotBlank()) { "注册接口返回空响应（HTTP $code）" }
            code to JSONObject(text)
        } catch (e: Exception) {
            val detail = "设备注册请求失败：${e.message ?: e.javaClass.simpleName}"
            prefs.edit().putString("last_registration_error", detail).apply()
            if (hasCachedIdentity) return existingId!! to existingIid!!
            throw IllegalStateException(detail, e)
        } finally { connection.disconnect() }
        val payload = response.optJSONObject("data") ?: response.optJSONObject("result") ?: response
        val deviceId = payload.optString("device_id")
        val iid = payload.optString("install_id")
        if (deviceId.isBlank() || deviceId == "0" || iid.isBlank() || iid == "0") {
            val code = response.opt("message")?.toString()?.takeIf { it.isNotBlank() }
                ?: response.opt("status_msg")?.toString()?.takeIf { it.isNotBlank() }
                ?: response.opt("status_code")?.toString()?.takeIf { it.isNotBlank() }
                ?: "注册响应未提供错误说明"
            val idProblem = if (deviceId == "0" || iid == "0") "服务端返回 device_id=0 或 install_id=0" else "响应缺少有效设备标识"
            val detail = "设备注册失败（HTTP $responseCode）：$idProblem；$code"
            prefs.edit().putString("last_registration_error", detail).apply()
            if (hasCachedIdentity) return existingId!! to existingIid!!
            error(detail)
        }
        val token = payload.optString("device_token", response.optString("device_token", ""))
        check(prefs.edit()
            .putString("device_id", deviceId)
            .putString("install_id", iid)
            .putString("openudid", openudid)
            .putString("cdid", cdid)
            .putString("clientudid", clientudid)
            .putString("device_token", token)
            .putString("registration_profile", REGISTRATION_PROFILE)
            .putLong("last_registration_ms", System.currentTimeMillis())
            .remove("last_registration_error")
            .commit()) {
            "无法保存本机设备注册标识"
        }
        return deviceId to iid
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
    private fun randomOpenudid(): String = ByteArray(8)
        .also { SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(Locale.ROOT, it) }
    private fun md5Hex(value: String): String = MessageDigest.getInstance("MD5")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(Locale.ROOT, it) }
}
