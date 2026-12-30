package io.github.aftercolour.lyra

import android.util.Base64
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private val ONE = byteArrayOf(1)

private fun part(header: String?, name: String) = header?.split(',', ';')?.map { it.trim() }?.find { it.startsWith("$name=") }
    ?.let { runCatching { Base64.decode(it.substringAfter('=').trim('"'), Base64.URL_SAFE) }.getOrNull() }

private fun decrypt(key: ByteArray, nonce: ByteArray, data: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").run {
    init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
    doFinal(data)
}

/**
 * Opens a message of Web Push (RFC 8291), or gives null. [keys] are those of [syncNewKeyPair]. The two headers are there with
 * the older kind of encryption, "aesgcm", alone.
 */
internal fun pushOpen(keys: ByteArray, auth: ByteArray, message: ByteArray, encryption: String? = null, cryptoKey: String? = null): ByteArray? = runCatching {
    val own = keys.copyOf(65)
    val oldSalt = part(encryption, "salt")
    val oldKey = part(cryptoKey, "dh")
    if (oldSalt != null && oldKey != null) {
        val info = "P-256\u0000".toByteArray() + byteArrayOf(0, 65) + own + byteArrayOf(0, 65) + oldKey
        val secret = hmac(hmac(auth, syncAgree(keys, oldKey)!!), "Content-Encoding: auth\u0000".toByteArray(), ONE)
        val base = hmac(oldSalt, secret)
        val plain = decrypt(hmac(base, "Content-Encoding: aesgcm\u0000".toByteArray(), info, ONE).copyOf(16), hmac(base, "Content-Encoding: nonce\u0000".toByteArray(), info, ONE).copyOf(12), message)
        val padding = ByteBuffer.wrap(plain).short.toInt() and 0xffff
        return@runCatching plain.copyOfRange(2 + padding, plain.size)
    }
    val head = ByteBuffer.wrap(message)
    val salt = ByteArray(16).also(head::get)
    val record = head.int
    val key = ByteArray(head.get().toInt() and 0xff).also(head::get)
    val sealed = ByteArray(head.remaining()).also(head::get)
    // One record has to hold it all.
    require(key.size == 65 && sealed.size <= record)
    val secret = hmac(hmac(auth, syncAgree(keys, key)!!), "WebPush: info\u0000".toByteArray(), own, key, ONE)
    val base = hmac(salt, secret)
    val plain = decrypt(hmac(base, "Content-Encoding: aes128gcm\u0000".toByteArray(), ONE).copyOf(16), hmac(base, "Content-Encoding: nonce\u0000".toByteArray(), ONE).copyOf(12), sealed)
    val end = plain.indexOfLast { it != 0.toByte() }
    require(end >= 0 && plain[end] == 2.toByte())
    plain.copyOf(end)
}.getOrNull()
