package app.lightyin.android

import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Field encoding used by the Douyin passport SDK for sensitive form values such as
 * mobile numbers, verification codes and SMS types: every UTF-8 byte is XORed with 0x05
 * and the result is Base64 encoded without line wrapping.
 */
object PassportCrypto {
    fun encode(value: String): String {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        for (index in bytes.indices) {
            bytes[index] = ((bytes[index].toInt() and 0xff) xor 0x05).toByte()
        }
        return Base64.getEncoder().encodeToString(bytes)
    }

    fun encodeMobile(mobile: String): String = encode(mobile)
    fun encodeSmsType(type: Int): String = encode(type.toString())
}
