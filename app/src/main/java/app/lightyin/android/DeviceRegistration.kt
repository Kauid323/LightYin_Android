package app.lightyin.android

import android.content.Context
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Registers a per-install identity from this device's real Android properties. */
internal object DeviceRegistration {
    private const val HOST = "https://log.snssdk.com"
    private const val PATH = "/service/2/device_register/"
    private const val PREFS = "device_identity"

    fun getOrRegister(context: Context): Pair<String, String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existingId = prefs.getString("device_id", null)
        val existingIid = prefs.getString("install_id", null)
        if (!existingId.isNullOrBlank() && !existingIid.isNullOrBlank()) return existingId to existingIid

        val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?.takeIf { it.isNotBlank() && it != "9774d56d682e549c" }
            ?: error("Android 无法提供本机 Android ID，设备注册已停止")
        val openudid = MessageDigest.getInstance("SHA-256")
            .digest(androidId.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
        val cdid = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val dm = context.resources.displayMetrics
        val widthDp = (dm.widthPixels / dm.density).toInt().coerceAtLeast(1)
        val heightDp = (dm.heightPixels / dm.density).toInt().coerceAtLeast(1)
        val pkg = context.packageManager.getPackageInfo(context.packageName, 0)

        val queryParams = linkedMapOf(
            "device_platform" to "android", "aid" to "392139", "app_name" to "aweme",
            "version_code" to "260306", "version_name" to "26.3.6", "device_id" to "0", "iid" to "0",
            "openudid" to openudid, "channel" to "update", "device_type" to Build.MODEL,
            "os_version" to Build.VERSION.RELEASE, "os_api" to Build.VERSION.SDK_INT.toString(),
            "resolution" to "${dm.widthPixels}*${dm.heightPixels}", "dpi" to dm.densityDpi.toString(),
            "language" to Locale.getDefault().language, "region" to (Locale.getDefault().country.ifBlank { "CN" }),
            "tz_name" to TimeZone.getDefault().id, "carrier_region" to "CN", "ac" to "unknown",
            "manifest_version_code" to "236", "update_version_code" to "260306", "cdid" to cdid,
            "app_language" to Locale.getDefault().language, "app_type" to "normal", "build_number" to "2.3.6",
            "host_abi" to Build.SUPPORTED_ABIS.firstOrNull().orEmpty(), "is_pad" to "0",
            "ssmix" to "a", "ts" to (now / 1000L).toString(), "tt_data" to "a", "_rticket" to now.toString(),
        )
        val query = queryParams.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
        val header = JSONObject().apply {
            put("display_name", "抖音精选"); put("update_version_code", 260306); put("manifest_version_code", 236)
            put("aid", "392139"); put("channel", "update"); put("package", "com.ss.android.yumme.video")
            put("app_version", "2.3.6"); put("version_code", "260306"); put("sdk_version", "2.10.1-rc.18-setIntervalThrowable")
            put("sdk_target_version", 30); put("os", "Android"); put("os_version", Build.VERSION.RELEASE)
            put("os_api", Build.VERSION.SDK_INT); put("device_model", Build.MODEL); put("device_brand", Build.BRAND)
            put("device_manufacturer", Build.MANUFACTURER); put("cpu_abi", Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
            put("density_dpi", dm.densityDpi); put("resolution", "${dm.widthPixels}*${dm.heightPixels}")
            put("language", Locale.getDefault().language); put("timezone", TimeZone.getDefault().rawOffset / 3600000)
            put("access", "unknown"); put("cdid", cdid); put("openudid", openudid); put("clientudid", androidId)
            put("tz_name", TimeZone.getDefault().id); put("tz_offset", TimeZone.getDefault().rawOffset / 1000)
            put("req_id", UUID.randomUUID().toString()); put("device_platform", "android")
            put("custom", JSONObject().put("is_kids_mode", 0).put("filter_warn", 0)
                .put("user_period", 0).put("screen_height_dp", heightDp).put("screen_width_dp", widthDp)
                .put("apk_last_update_time", pkg.lastUpdateTime).put("web_ua", ""))
            put("apk_first_install_time", pkg.firstInstallTime); put("is_system_app", 0); put("sdk_flavor", "global"); put("guest_mode", 0)
        }
        val plain = JSONObject().put("magic_tag", "ss_app_log").put("header", header).put("_gen_time", now)
            .toString().toByteArray(Charsets.UTF_8)
        val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(plain) } }.toByteArray()
        val body = DouyinSigner.ttEncrypt(zipped)
        val signing = DouyinSigner.headers(
            PATH, query, body, deviceId = "0", iid = "0", versionName = "26.3.6", deviceType = Build.MODEL,
        )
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
        val response = try {
            connection.outputStream.use { it.write(body) }
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                if (connection.contentEncoding.equals("gzip", true)) GZIPInputStream(input).use { it.readBytes() } else input.readBytes()
            } ?: ByteArray(0)
            JSONObject(bytes.toString(Charsets.UTF_8))
        } finally { connection.disconnect() }
        val deviceId = response.optString("device_id")
        val iid = response.optString("install_id")
        check(deviceId.isNotBlank() && deviceId != "0" && iid.isNotBlank() && iid != "0") {
            response.optString("message").ifBlank { "服务端没有返回本机设备注册标识" }
        }
        check(prefs.edit().putString("device_id", deviceId).putString("install_id", iid).putString("openudid", openudid).commit()) {
            "无法保存本机设备注册标识"
        }
        return deviceId to iid
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
