package app.lightyin.android

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Pure-JVM implementation of the authorized Douyin精选 signing stack. */
object DouyinSigner {
    private const val DEFAULT_AID = 392139
    private const val LICENSE_ID = 1611921764
    private const val SDK_VERSION = "v04.04.05-ov-android"
    private const val SDK_VERSION_INT = 134744640
    private val random = SecureRandom()

    private val gorgonKey = byteArrayOf(
        0xDF.toByte(), 0x77, 0xB9.toByte(), 0x40, 0xB9.toByte(), 0x9B.toByte(), 0x84.toByte(), 0x83.toByte(),
        0xD1.toByte(), 0xB9.toByte(), 0xCB.toByte(), 0xD1.toByte(), 0xF7.toByte(), 0xC2.toByte(), 0xB9.toByte(), 0x85.toByte(),
        0xC3.toByte(), 0xD0.toByte(), 0xFB.toByte(), 0xC3.toByte(),
    )
    private val argusSignKey = hex("ac1adaae95a7af94a5114ab3b3a97dd80050aa0a39314c40528caec95256c28c")
    private val simonKey = hex("fc78e0a9657a0c748ce51559903ccf03510e51d3cff232d71343e88a321c5304")
    private val ttEncryptConstant = hex("4dd4c2e6b83162090e52b3c7a6733ba41cb2462b829ab58a196b39db57177524f49baf7f08e8d68d26a72e37c1a95a2f1f05a51892aef2949732b62a38aadd58")

    fun ttEncrypt(data: ByteArray): ByteArray {
        require(data.isNotEmpty()) { "ttEncrypt input cannot be empty" }
        val stream = ByteArray(32).also(random::nextBytes)
        val material = MessageDigest.getInstance("SHA-512").digest(
            MessageDigest.getInstance("SHA-512").digest(stream) + ttEncryptConstant,
        )
        val payload = MessageDigest.getInstance("SHA-512").digest(data) + data
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(material.copyOfRange(0, 16), "AES"), IvParameterSpec(material.copyOfRange(16, 32)))
        return hex("746305100000") + stream + cipher.doFinal(payload)
    }

    /**
     * Builds X-Gorgon, X-Khronos, X-Argus, X-Ladon, X-SS-STUB and X-SS-REQ-TICKET.
     * The raw [query] is signed without reordering or re-encoding it. [iid] is required as part
     * of the caller's device identity contract but is not a field in this Argus protobuf format.
     */
    fun headers(
        path: String,
        query: String,
        body: ByteArray? = null,
        deviceId: String,
        iid: String,
        versionName: String,
        deviceType: String = "Android",
        aid: Int = DEFAULT_AID,
        cookie: String? = null,
    ): Map<String, String> {
        require(deviceId.isNotBlank()) { "deviceId must be provided by the caller" }
        require(iid.isNotBlank()) { "iid must be provided by the caller" }
        require(versionName.isNotBlank()) { "versionName must be provided by the caller" }
        val ts = System.currentTimeMillis() / 1000L
        val signedUrl = path + if (query.isEmpty()) "" else "?$query"
        return linkedMapOf(
            "X-Gorgon" to xGorgon(signedUrl, body, ts, cookie),
            "X-Khronos" to ts.toString(),
            "X-Argus" to xArgus(signedUrl, body, ts, deviceId, versionName, deviceType, aid),
            "X-Ladon" to xLadon(ts, aid),
            "X-SS-STUB" to md5(body?.takeIf { it.isNotEmpty() } ?: ByteArray(0)).toHex().uppercase(Locale.ROOT),
            "X-SS-REQ-TICKET" to System.currentTimeMillis().toString(),
        )
    }

    private fun xGorgon(url: String, body: ByteArray?, ts: Long, cookie: String?): String {
        val input = md5(url.toByteArray(StandardCharsets.UTF_8)).toHex() +
            (if (body != null && body.isNotEmpty()) md5(body).toHex() else "0".repeat(32)) +
            (if (!cookie.isNullOrEmpty()) md5(cookie.toByteArray(StandardCharsets.UTF_8)).toHex() else "0".repeat(32)) +
            "0".repeat(32)
        val plain = ByteArray(20)
        for (i in 0 until 12) plain[i] = input.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        plain[12] = 0
        plain[13] = 6
        plain[14] = 0x0B
        plain[15] = 0x1C
        plain[16] = (ts ushr 24).toByte()
        plain[17] = (ts ushr 16).toByte()
        plain[18] = (ts ushr 8).toByte()
        plain[19] = ts.toByte()
        val state = IntArray(20) { (plain[it].toInt() and 0xff) xor (gorgonKey[it].toInt() and 0xff) }
        for (i in state.indices) {
            val swapped = ((state[i] shl 4) or (state[i] ushr 4)) and 0xff
            val reversed = Integer.reverse((swapped xor state[(i + 1) % 20]) and 0xff) ushr 24
            state[i] = (reversed.inv() xor 20) and 0xff
        }
        return "0408b0d30000" + state.joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    private fun xArgus(
        url: String,
        body: ByteArray?,
        ts: Long,
        deviceId: String,
        versionName: String,
        deviceType: String,
        aid: Int,
    ): String {
        val bodyHash = sm3(if (body != null && body.isNotEmpty()) body else ByteArray(16)).copyOfRange(0, 6)
        val queryHash = sm3(if (url.isNotEmpty()) url.toByteArray(StandardCharsets.UTF_8) else ByteArray(16)).copyOfRange(0, 6)
        val bean = linkedMapOf<Int, Any>(
            1 to (0x20200929L shl 1), 2 to 2,
            3 to (random.nextInt() and 0x7fffffff), 4 to aid.toString(), 5 to deviceId,
            6 to LICENSE_ID.toString(), 7 to versionName, 8 to SDK_VERSION, 9 to SDK_VERSION_INT,
            10 to ByteArray(8), 11 to 0, 12 to (ts shl 1), 13 to bodyHash, 14 to queryHash,
            15 to linkedMapOf<Int, Any>(1 to 1, 2 to 1, 3 to 1, 7 to 3348294860L),
            16 to "", 20 to "none", 21 to 738,
            23 to linkedMapOf<Int, Any>(1 to deviceType, 2 to 8196, 4 to 2162219008L),
            25 to 2,
        )
        val plain = pkcs7(encodeProto(bean))
        val encrypted = ByteArray(plain.size)
        val key = LongArray(4) { littleLong(simonKey, it * 8) }
        for (offset in plain.indices step 16) {
            val block = simonEncrypt(littleLong(plain, offset), littleLong(plain, offset + 8), key)
            putLittleLong(encrypted, offset, block.first)
            putLittleLong(encrypted, offset + 8, block.second)
        }
        val buffer = ByteArray(8 + encrypted.size)
        val prefix = byteArrayOf(0xF2.toByte(), 0xF7.toByte(), 0xFC.toByte(), 0xFF.toByte(), 0xF2.toByte(), 0xF7.toByte(), 0xFC.toByte(), 0xFF.toByte())
        prefix.copyInto(buffer)
        encrypted.copyInto(buffer, 8)
        for (i in 8 until buffer.size) buffer[i] = (buffer[i].toInt() xor (buffer[i % 8].toInt() and 0xff)).toByte()
        val wrapped = ByteArray(9 + buffer.size + 2)
        byteArrayOf(0xA6.toByte(), 0x6E, 0xAD.toByte(), 0x9F.toByte(), 0x77, 0x01, 0xD0.toByte(), 0x0C, 0x18).copyInto(wrapped)
        for (i in buffer.indices) wrapped[9 + i] = buffer[buffer.lastIndex - i]
        wrapped[wrapped.size - 2] = 'a'.code.toByte()
        wrapped[wrapped.size - 1] = 'o'.code.toByte()
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(md5(argusSignKey.copyOfRange(0, 16)), "AES"),
            IvParameterSpec(md5(argusSignKey.copyOfRange(16, 32))),
        )
        return Base64.getEncoder().encodeToString(byteArrayOf(0xF2.toByte(), 0x81.toByte()) + cipher.doFinal(wrapped))
    }

    private fun simonEncrypt(p0: Long, p1: Long, userKey: LongArray): Pair<Long, Long> {
        val roundKeys = LongArray(72)
        userKey.copyInto(roundKeys, endIndex = 4)
        val z = 0x3DC94C3A046D678BuL.toLong()
        for (i in 4 until 72) {
            var tmp = java.lang.Long.rotateLeft(roundKeys[i - 1], 61) xor roundKeys[i - 3]
            tmp = tmp xor java.lang.Long.rotateLeft(tmp, 63)
            roundKeys[i] = roundKeys[i - 4].inv() xor tmp xor ((z ushr ((i - 4) % 62)) and 1L) xor 3L
        }
        var x = p0
        var y = p1
        for (i in 0 until 72) {
            val f = (java.lang.Long.rotateLeft(y, 1) and java.lang.Long.rotateLeft(y, 8)) xor java.lang.Long.rotateLeft(y, 2)
            val next = y
            y = x xor f xor roundKeys[i]
            x = next
        }
        return x to y
    }

    private fun xLadon(ts: Long, aid: Int): String {
        val salt = ByteArray(4).also(random::nextBytes)
        val seed = md5(salt + aid.toString().toByteArray(StandardCharsets.UTF_8)).toHex().toByteArray(StandardCharsets.US_ASCII)
        val schedule = LongArray(36)
        for (i in 0 until 4) schedule[i] = littleLong(seed, i * 8)
        var b0 = schedule[0]
        var b8 = schedule[1]
        val pending = mutableListOf(schedule[2], schedule[3])
        for (i in 0 until 34) {
            val x9 = b0
            var x8 = java.lang.Long.rotateLeft(b8, 56) + x9
            x8 = x8 xor i.toLong()
            pending.add(x8)
            x8 = x8 xor java.lang.Long.rotateLeft(x9, 3)
            schedule[i + 1] = x8
            b0 = x8
            b8 = pending.removeAt(0)
        }
        val plain = pkcs7("$ts-$LICENSE_ID-$aid".toByteArray(StandardCharsets.UTF_8))
        val output = ByteArray(4 + plain.size)
        salt.copyInto(output)
        for (offset in plain.indices step 16) {
            var d0 = littleLong(plain, offset)
            var d1 = littleLong(plain, offset + 8)
            for (j in 0 until 34) {
                d1 = schedule[j] xor (d0 + java.lang.Long.rotateLeft(d1, 56))
                d0 = d1 xor java.lang.Long.rotateLeft(d0, 3)
            }
            putLittleLong(output, offset + 4, d0)
            putLittleLong(output, offset + 12, d1)
        }
        return Base64.getEncoder().encodeToString(output)
    }

    private fun encodeProto(fields: Map<Int, Any>): ByteArray {
        val output = ByteArrayOutputStream()
        for ((field, value) in fields) {
            when (value) {
                is Boolean -> { writeVarint(output, (field shl 3).toLong()); writeVarint(output, if (value) 1 else 0) }
                is Int -> { writeVarint(output, (field shl 3).toLong()); writeVarint(output, value.toLong()) }
                is Long -> { writeVarint(output, (field shl 3).toLong()); writeVarint(output, value) }
                is String -> { val bytes = value.toByteArray(StandardCharsets.UTF_8); writeVarint(output, ((field shl 3) or 2).toLong()); writeVarint(output, bytes.size.toLong()); output.write(bytes) }
                is ByteArray -> { writeVarint(output, ((field shl 3) or 2).toLong()); writeVarint(output, value.size.toLong()); output.write(value) }
                is Map<*, *> -> {
                    @Suppress("UNCHECKED_CAST") val nested = encodeProto(value as Map<Int, Any>)
                    writeVarint(output, ((field shl 3) or 2).toLong()); writeVarint(output, nested.size.toLong()); output.write(nested)
                }
                else -> error("Unsupported protobuf value: ${value::class}")
            }
        }
        return output.toByteArray()
    }

    private fun writeVarint(output: ByteArrayOutputStream, input: Long) {
        var value = input and 0xffffffffL
        while (value >= 0x80L) {
            output.write(((value and 0x7fL) or 0x80L).toInt())
            value = value ushr 7
        }
        output.write(value.toInt() and 0x7f)
    }

    private fun sm3(input: ByteArray): ByteArray {
        val bitLength = input.size.toLong() * 8L
        val padLength = (56 - ((input.size + 1) % 64) + 64) % 64
        val message = ByteArray(input.size + 1 + padLength + 8)
        input.copyInto(message)
        message[input.size] = 0x80.toByte()
        ByteBuffer.wrap(message, message.size - 8, 8).order(ByteOrder.BIG_ENDIAN).putLong(bitLength)
        var state = intArrayOf(1937774191, 1226093241, 388252375, -628488704, -1452320820, 372324522, -477814123, -1325724082)
        for (offset in message.indices step 64) {
            val w = IntArray(68)
            for (i in 0 until 16) w[i] = ByteBuffer.wrap(message, offset + i * 4, 4).order(ByteOrder.BIG_ENDIAN).int
            for (j in 16 until 68) {
                val t = w[j - 16] xor w[j - 9] xor Integer.rotateLeft(w[j - 3], 15)
                w[j] = p1(t) xor Integer.rotateLeft(w[j - 13], 7) xor w[j - 6]
            }
            var a = state[0]; var b = state[1]; var c = state[2]; var d = state[3]
            var e = state[4]; var f = state[5]; var g = state[6]; var h = state[7]
            for (j in 0 until 64) {
                val tj = if (j < 16) 0x79cc4519 else 0x7a879d8a
                val ss1 = Integer.rotateLeft(Integer.rotateLeft(a, 12) + e + Integer.rotateLeft(tj, j), 7)
                val ss2 = ss1 xor Integer.rotateLeft(a, 12)
                val ff = if (j < 16) a xor b xor c else (a and b) or (a and c) or (b and c)
                val gg = if (j < 16) e xor f xor g else (e and f) or (e.inv() and g)
                val tt1 = ff + d + ss2 + (w[j] xor w[j + 4])
                val tt2 = gg + h + ss1 + w[j]
                d = c; c = Integer.rotateLeft(b, 9); b = a; a = tt1
                h = g; g = Integer.rotateLeft(f, 19); f = e
                e = tt2 xor Integer.rotateLeft(tt2, 9) xor Integer.rotateLeft(tt2, 17)
            }
            state = intArrayOf(state[0] xor a, state[1] xor b, state[2] xor c, state[3] xor d, state[4] xor e, state[5] xor f, state[6] xor g, state[7] xor h)
        }
        val output = ByteArray(32)
        for (i in state.indices) ByteBuffer.wrap(output, i * 4, 4).order(ByteOrder.BIG_ENDIAN).putInt(state[i])
        return output
    }

    private fun p1(value: Int): Int = value xor Integer.rotateLeft(value, 15) xor Integer.rotateLeft(value, 23)
    private fun pkcs7(data: ByteArray): ByteArray { val n = 16 - data.size % 16; return data + ByteArray(n) { n.toByte() } }
    private fun littleLong(data: ByteArray, offset: Int): Long { var out = 0L; for (i in 0 until 8) out = out or ((data[offset + i].toLong() and 0xffL) shl (i * 8)); return out }
    private fun putLittleLong(data: ByteArray, offset: Int, value: Long) { for (i in 0 until 8) data[offset + i] = (value ushr (i * 8)).toByte() }
    private fun md5(data: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(data)
    private fun hex(value: String): ByteArray {
        require(value.length % 2 == 0) { "hex string must have an even length" }
        return value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
}
