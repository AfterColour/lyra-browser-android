package io.github.aftercolour.lyra

import android.util.Base64
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// The encryption of what is put on the drive. One secret of 16 bytes, which the user can write down as the recovery code,
// opens all of it. Lyra for Windows has the same in src/sync/SyncCrypto.cpp, and tests/sync/vectors.txt there is for both.

const val SYNC_SECRET = 16

private val random = SecureRandom()
fun syncRandom(bytes: Int) = ByteArray(bytes).also(random::nextBytes)
fun syncSha256(vararg data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run { data.forEach(::update); digest() }
fun syncHex(data: ByteArray) = data.joinToString("") { "%02x".format(it) }
fun syncBase64(data: ByteArray): String = Base64.encodeToString(data, Base64.NO_WRAP)
/** Empty if the text is none. */
fun syncUnbase64(text: String): ByteArray = runCatching { Base64.decode(text, Base64.NO_WRAP) }.getOrDefault(ByteArray(0))

internal fun hmac(key: ByteArray, vararg data: ByteArray) = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); data.forEach(::update); doFinal() }

/** HKDF-SHA256 (RFC 5869) without salt. */
fun syncDerive(secret: ByteArray, purpose: String, bytes: Int): ByteArray {
    val key = hmac(ByteArray(32), secret)
    var out = ByteArray(0)
    var last = ByteArray(0)
    var i = 1
    while (out.size < bytes) { last = hmac(key, last, purpose.toByteArray(), byteArrayOf(i++.toByte())); out += last }
    return out.copyOf(bytes)
}

// A sealed file: "LYRA", 1, the id of the key (8), the nonce (12), the data in AES-256-GCM, its tag (16). The name of the
// file is sealed in, so that nobody can put one file in the place of another.
private val MAGIC = byteArrayOf('L'.code.toByte(), 'Y'.code.toByte(), 'R'.code.toByte(), 'A'.code.toByte(), 1)
private const val HEAD = 13
private const val NONCE = 12

fun syncKeyId(secret: ByteArray) = syncDerive(secret, "lyra sync key id", 8)

private fun cipher(mode: Int, secret: ByteArray, nonce: ByteArray, head: ByteArray, name: String) = Cipher.getInstance("AES/GCM/NoPadding").apply {
    init(mode, SecretKeySpec(syncDerive(secret, "lyra sync files", 32), "AES"), GCMParameterSpec(128, nonce))
    updateAAD(head + name.toByteArray())
}

fun syncSeal(secret: ByteArray, name: String, plain: ByteArray, nonce: ByteArray = syncRandom(NONCE)): ByteArray {
    val head = MAGIC + syncKeyId(secret)
    return head + nonce + cipher(Cipher.ENCRYPT_MODE, secret, nonce, head, name).doFinal(plain)
}

/** Null if it was sealed with another secret or under another name, or was changed. */
fun syncOpen(secret: ByteArray, name: String, sealed: ByteArray): ByteArray? {
    if (sealed.size < HEAD + NONCE + 16 || !sealed.copyOf(HEAD).contentEquals(MAGIC + syncKeyId(secret))) return null
    return runCatching {
        cipher(Cipher.DECRYPT_MODE, secret, sealed.copyOfRange(HEAD, HEAD + NONCE), sealed.copyOf(HEAD), name).doFinal(sealed, HEAD + NONCE, sealed.size - HEAD - NONCE)
    }.getOrNull()
}

private const val CODE_DIGITS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

/** The recovery code: 128 bits and two of nothing are 26 letters; two more are the check. */
fun syncCodeOf(secret: ByteArray): String {
    val all = secret + 0
    val sum = syncSha256("lyra code".toByteArray(), secret)
    fun byte(i: Int) = if (i < all.size) all[i].toInt() and 255 else 0
    val letters = List(26) { i -> val bit = i * 5; (byte(bit / 8) shl 8 or byte(bit / 8 + 1)) shr (11 - bit % 8) } + sum[0].toInt() + sum[1].toInt()
    return letters.map { CODE_DIGITS[it and 31] }.chunked(4).joinToString("-") { it.joinToString("") }
}

/** Null if there is a mistake in the code. Takes it without dashes, in small letters, and with letters in place of the digits they look like. */
fun syncSecretOf(code: String): ByteArray? {
    val letters = code.filter { it !in "- \r\n\t" }.uppercase().replace('O', '0').replace('I', '1').replace('L', '1')
    if (letters.length != 28 || letters.any { it !in CODE_DIGITS }) return null
    var bits = BigInteger.ZERO
    for (c in letters.take(26)) bits = bits.shiftLeft(5).or(BigInteger.valueOf(CODE_DIGITS.indexOf(c).toLong()))
    val secret = fixed(bits.shiftRight(2), SYNC_SECRET)
    return secret.takeIf { syncCodeOf(it).replace("-", "") == letters }
}

private fun fixed(n: BigInteger, size: Int): ByteArray {
    val bytes = n.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
    return ByteArray(size - bytes.size) + bytes
}

private val CURVE: ECParameterSpec by lazy { AlgorithmParameters.getInstance("EC").run { init(ECGenParameterSpec("secp256r1")); getParameterSpec(ECParameterSpec::class.java) } }

/** On the curve P-256: the private one is 4, x, y, d (97 bytes), the public one the first 65 of them. */
fun syncNewKeyPair(): ByteArray {
    val pair = KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1")); generateKeyPair() }
    val at = (pair.public as ECPublicKey).w
    return byteArrayOf(4) + fixed(at.affineX, 32) + fixed(at.affineY, 32) + fixed((pair.private as ECPrivateKey).s, 32)
}

private fun number(key: ByteArray, from: Int) = BigInteger(1, key.copyOfRange(from, from + 32))

/** The SHA-256 of what only the two key pairs can work out, or null if the other key is none. */
fun syncShared(priv: ByteArray, theirs: ByteArray): ByteArray? = syncAgree(priv, theirs)?.let { syncSha256(it) }

/** What only the two key pairs can work out, or null if the other key is none. */
internal fun syncAgree(priv: ByteArray, theirs: ByteArray): ByteArray? = runCatching {
    require(priv.size == 97 && theirs.size == 65 && theirs[0] == 4.toByte())
    val x = number(theirs, 1)
    val y = number(theirs, 33)
    val p = (CURVE.curve.field as ECFieldFp).p
    // A point beside the curve would tell something of the private key.
    require(x < p && y < p && (y * y - (x * x * x + CURVE.curve.a * x + CURVE.curve.b)).mod(p) == BigInteger.ZERO)
    val keys = KeyFactory.getInstance("EC")
    KeyAgreement.getInstance("ECDH").run {
        init(keys.generatePrivate(ECPrivateKeySpec(number(priv, 65), CURVE)))
        doPhase(keys.generatePublic(ECPublicKeySpec(ECPoint(x, y), CURVE)), true)
        generateSecret()
    }
}.getOrNull()
