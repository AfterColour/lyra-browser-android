package io.github.aftercolour.lyra

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import org.wpewebkit.wpeview.PublicSuffixList
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

const val PASSWORDS_IN_LYRA = 0
/** Android's Autofill, with the password service that the user chose there. */
const val PASSWORDS_IN_PHONE = 1
const val PASSWORDS_NOWHERE = 2

/** Used on the main thread. The file is encrypted with a key that itself is encrypted by one that never leaves Android's keystore. */
class Passwords(context: Context) {
    private val path = File(context.filesDir, "passwords.dat")
    private val file = AtomicFile(path)
    private val logins = mutableStateListOf<Login>()
    /** The list, with what the synchronization has to know of it. */
    private val store = SyncLogins(logins)
    private val refused = mutableStateListOf<String>()
    private var key: SecretKey? = null
    private var wrappedKey = ByteArray(0)

    /** The passwords are there, but Android does not give the key now. Nothing is written over them. */
    var isLocked by mutableStateOf(false)
        private set
    var onFailure: () -> Unit = {}

    /** Counts what the user changed. */
    var version = 0
        private set

    init {
        if (path.exists()) try { read() } catch (e: Exception) {
            Log.w("Lyra", "Passwords cannot be read: ${e.javaClass.simpleName}")
            // Without its key, as after the app's data came from another device, the file is of no use to anyone.
            if (e is AEADBadTagException || e is KeyGone) path.renameTo(File(path.path + ".lost")) else isLocked = true
        }
        if (store.prune(System.currentTimeMillis())) write()
    }

    val all: List<Login> get() = logins.sortedWith(compareBy({ siteOf(it.origin) }, { it.name.lowercase() }))

    /** The sites whose sign-ins Lyra does not offer to save. */
    val never: List<String> get() = refused.sortedBy(::siteOf)

    /** Those for a form of [origin]: its own, latest first, then those of the same site at other addresses. */
    fun forOrigin(origin: String): List<Login> {
        val site = ownSite(origin)
        val (own, others) = logins.filter { it.origin == origin || (site != null && ownSite(it.origin) == site) }.partition { it.origin == origin }
        return own.sortedByDescending { it.used } + others.sortedByDescending { it.used }.filter { other -> own.none { it.name == other.name } }
    }

    fun find(origin: String, name: String) = logins.find { it.origin == origin && it.name == name }

    /** Adds the sign-in, or gives the saved one with the same name another password. */
    fun save(origin: String, name: String, password: String) {
        val now = System.currentTimeMillis()
        store.set(origin, name, password, now, now)
        refused.remove(origin)
        changed()
    }

    /** False if there is another sign-in with the new name already. */
    fun change(old: Login, name: String, password: String): Boolean {
        if (name != old.name && find(old.origin, name) != null) return false
        // It may have changed since, or be gone, by another device.
        val used = find(old.origin, old.name)?.used ?: old.used
        val now = System.currentTimeMillis()
        if (name != old.name) store.remove(old.origin, old.name, now)
        store.set(old.origin, name, password, used, now)
        changed()
        return true
    }

    fun touch(login: Login) {
        val at = logins.indexOfFirst { it.origin == login.origin && it.name == login.name }
        if (at < 0) return
        logins[at] = logins[at].copy(used = System.currentTimeMillis())
        write()
    }

    /** Removes the sign-in, and tells how to bring it back. */
    fun remove(login: Login): () -> Unit {
        val was = find(login.origin, login.name) ?: return {}
        store.remove(was.origin, was.name, System.currentTimeMillis())
        changed()
        return {
            if (find(was.origin, was.name) == null) {
                store.set(was.origin, was.name, was.password, was.used, System.currentTimeMillis())
                if (was.old.isNotEmpty()) logins[logins.lastIndex] = logins.last().copy(old = was.old, oldStamp = was.oldStamp)
                changed()
            }
        }
    }

    fun removeAll() {
        val now = System.currentTimeMillis()
        for (login in logins.toList()) store.remove(login.origin, login.name, now)
        changed()
    }

    private fun changed() {
        version++
        write()
    }

    // ---- for the synchronization

    /** Null while they cannot be read. */
    fun forSync() = store.takeIf { !isLocked }

    /** Whether the list that the synchronization has changed is in the file. */
    fun keep() = write()

    fun forgetSync() { if (!isLocked && store.forget()) write() }

    fun refuse(origin: String) {
        if (origin !in refused) refused += origin
        write()
    }

    fun allow(origin: String) {
        refused.remove(origin)
        write()
    }

    fun isRefused(origin: String) = origin in refused

    /** What [import] did: how many sign-ins are new, and how many are here with another password, which stays. */
    class Imported(val added: Int, val kept: Int)

    /** Takes the passwords out of a .csv file of Chrome, Edge, Firefox, Bitwarden and the like. Null if it is no such file. */
    fun import(text: String): Imported? {
        val rows = readCsv(text.removePrefix("﻿"))
        val names = rows.firstOrNull()?.map { it.trim().lowercase() } ?: return null
        fun column(vararg wanted: String) = names.indexOfFirst { it in wanted }
        val url = column("url", "login_uri", "website", "origin", "origin_url")
        val name = column("username", "login_username", "login", "username_value")
        val password = column("password", "login_password", "password_value")
        if (url < 0 || password < 0) return null
        var added = 0
        var kept = 0
        for (row in rows.drop(1)) {
            // Bitwarden may list several addresses in one field.
            val address = row.getOrNull(url).orEmpty().substringBefore(',').trim()
            val origin = originOf(if ("://" in address) address else "https://$address") ?: continue
            val secret = row.getOrNull(password).orEmpty()
            if (secret.isEmpty()) continue
            val known = find(origin, row.getOrNull(name).orEmpty())
            if (known == null) {
                store.set(origin, row.getOrNull(name).orEmpty(), secret, 0, System.currentTimeMillis())
                added++
            } else if (known.password != secret) kept++
        }
        if (added > 0) changed()
        return Imported(added, kept)
    }

    /** A file as Chrome writes it, which other browsers and password managers read. */
    fun export(): String = "name,url,username,password\r\n" + all.joinToString("") { login ->
        listOf(siteOf(login.origin), login.origin + "/", login.name, login.password)
            .joinToString(",", postfix = "\r\n") { "\"" + it.replace("\"", "\"\"") + "\"" }
    }

    private class KeyGone : Exception()

    private fun read() {
        val data = ByteBuffer.wrap(file.readFully())
        fun part() = ByteArray(data.getInt()).also(data::get)
        try {
            if (data.get() != VERSION) throw IOException()
            val wrapped = part()
            val raw = decrypt(keystoreKey() ?: throw KeyGone(), wrapped)
            key = SecretKeySpec(raw, "AES")
            wrappedKey = wrapped
            val json = JSONObject(String(decrypt(checkNotNull(key), part())))
            val list = json.getJSONArray("logins")
            for (i in 0 until list.length()) list.getJSONArray(i).let { 
                logins += Login(it.getString(0), it.getString(1), it.getString(2), it.getLong(3), it.optString(4), it.optLong(5), it.optString(6), it.optString(7)) }
            store.joined = json.optBoolean("joined")
            json.optJSONObject("gone")?.let { gone -> for (k in gone.keys()) gone.getJSONArray(k).let { store.gone[k] = SyncRemoval(it.getString(0), it.getString(1), it.getLong(2)) } }
            val sites = json.getJSONArray("never")
            for (i in 0 until sites.length()) refused += sites.getString(i)
        } catch (e: Exception) {
            key = null
            logins.clear()
            store.gone.clear()
            store.joined = false
            refused.clear()
            throw e
        }
    }

    private fun write(): Boolean {
        if (isLocked) return false
        try {
            val secret = key ?: SecretKeySpec(ByteArray(32).also(SecureRandom()::nextBytes), "AES").also {
                wrappedKey = encrypt(keystoreKey() ?: newKeystoreKey(), it.encoded)
                key = it
            }
            val json = JSONObject().put("logins", JSONArray(logins.map { JSONArray(listOf(it.origin, it.name, it.password, it.used, it.stamp, it.changed, it.old, it.oldStamp)) }))
                .put("joined", store.joined).put("gone", JSONObject(store.gone.mapValues { (_, r) -> JSONArray(listOf(r.stamp, r.before, r.changed)) }))
                .put("never", JSONArray(refused.toList()))
            val data = encrypt(secret, json.toString().toByteArray())
            val bytes = ByteBuffer.allocate(9 + wrappedKey.size + data.size).put(VERSION).putInt(wrappedKey.size).put(wrappedKey).putInt(data.size).put(data).array()
            val out = file.startWrite()
            try { out.write(bytes); file.finishWrite(out) } catch (e: IOException) { file.failWrite(out); throw e }
            return true
        } catch (e: Exception) {
            Log.w("Lyra", "Passwords cannot be written: ${e.javaClass.simpleName}")
            onFailure()
            return false
        }
    }

    /** Gives up the passwords that Android has no key for now, so that new ones can be saved. */
    fun startOver() {
        path.renameTo(File(path.path + ".lost"))
        isLocked = false
    }

    private fun keystoreKey() = KeyStore.getInstance(KEYSTORE).apply { load(null) }.getKey(KEY_NAME, null) as SecretKey?

    private fun newKeystoreKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
        init(KeyGenParameterSpec.Builder(KEY_NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
    }.generateKey()

    // The text that is encrypted comes after the 12 bytes that make each encryption different.
    private fun encrypt(key: SecretKey, data: ByteArray): ByteArray =
        Cipher.getInstance(CIPHER).run { init(Cipher.ENCRYPT_MODE, key); iv + doFinal(data) }

    private fun decrypt(key: SecretKey, data: ByteArray): ByteArray =
        Cipher.getInstance(CIPHER).run { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12)); doFinal(data, 12, data.size - 12) }
}

private const val VERSION: Byte = 1
private const val KEYSTORE = "AndroidKeyStore"
private const val KEY_NAME = "lyra.passwords"
private const val CIPHER = "AES/GCM/NoPadding"

/** "https://example.com" out of an address there, as WebKit writes it, or null if it is not one of the web. */
fun originOf(address: String): String? {
    val uri = Uri.parse(address.trim())
    val scheme = uri.scheme?.lowercase()?.takeIf { it == "http" || it == "https" } ?: return null
    val host = uri.host?.lowercase()?.takeIf(String::isNotEmpty) ?: return null
    val port = uri.port.takeIf { it != -1 && it != (if (scheme == "https") 443 else 80) }
    return "$scheme://$host" + if (port != null) ":$port" else ""
}

/**
 * The name that the owner of a secure site registered, as "example.co.uk" for "https://login.example.co.uk". Null where
 * there is none, and for sites without HTTPS, which anyone in between could pass off as another address of the site.
 */
internal fun ownSite(origin: String): String? {
    if (!origin.startsWith("https://")) return null
    var host = Uri.parse(origin).host ?: return null
    // The numbers of an address have no owner of that kind.
    if (':' in host || host.all { it.isDigit() || it == '.' }) return null
    while (true) {
        val parent = host.substringAfter('.', "").ifEmpty { return null }
        if (PublicSuffixList.isPublicSuffix(parent)) return host
        host = parent
    }
}

/** The rows of a .csv file: fields in quotes can have commas, line ends and doubled quotes in them. */
private fun readCsv(text: String): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val field = StringBuilder()
    var quoted = false
    var i = 0
    fun endRow() {
        row += field.toString()
        field.clear()
        if (row.size > 1 || row[0].isNotEmpty()) rows += row
        row = mutableListOf()
    }
    while (i < text.length) {
        val c = text[i++]
        when {
            quoted && c == '"' -> if (text.getOrNull(i) == '"') { field.append('"'); i++ } else quoted = false
            quoted -> field.append(c)
            c == '"' -> quoted = true
            c == ',' -> { row += field.toString(); field.clear() }
            c == '\n' -> endRow()
            c != '\r' -> field.append(c)
        }
    }
    endRow()
    return rows
}
