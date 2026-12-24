package io.github.aftercolour.lyra

import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant

/** The user's Google Drive: a hidden folder that belongs to Lyra. Lyra sees nothing else there. */
class GoogleDrive : SyncDrive {
    /** Signed in for good, until the user or Google ends it. */
    var refreshToken = ""
    /** The address of the user, to show. */
    var account = ""
    private var access = ""
    private var accessUntil = 0L

    /** One attempt to sign in: [url] is the page to open, which ends at [redirect]. */
    class SignIn {
        internal val verifier = urlSafe(syncRandom(32))
        private val state = urlSafe(syncRandom(16))
        // Nobody listens there: Lyra takes the answer as the page is about to go to it.
        internal val redirect = "http://127.0.0.1:" + (49152 + syncRandom(2).let { (it[0].toInt() and 255 shl 8 or (it[1].toInt() and 255)) and 0x3FFF }) + "/lyra-sync"
        val url = SIGN + "?response_type=code&access_type=offline&prompt=consent&code_challenge_method=S256&client_id=" + encode(CLIENT) +
            "&scope=" + encode("https://www.googleapis.com/auth/drive.appdata") + "&redirect_uri=" + encode(redirect) + "&state=" + state +
            "&code_challenge=" + urlSafe(syncSha256(verifier.toByteArray()))

        fun isAnswer(address: String) = address.startsWith("$redirect?") && Uri.parse(address).getQueryParameter("state") == state
    }

    fun finish(signIn: SignIn, answer: String) {
        val code = Uri.parse(answer).getQueryParameter("code") ?: throw SyncFailure(SyncTrouble.SIGNED_OUT)
        token("grant_type=authorization_code&code=" + encode(code) + "&code_verifier=" + signIn.verifier + "&redirect_uri=" + encode(signIn.redirect))
        if (refreshToken.isEmpty()) throw SyncFailure(SyncTrouble.FAILED)
        account = try {
            JSONObject(String(ask("GET", "/drive/v3/about?fields=user(emailAddress)").data)).optJSONObject("user")?.optString("emailAddress").orEmpty()
        } catch (_: Exception) { "" }
    }

    /**
     * [last]: no other device is left. Only then is Google told: it takes the right back from Lyra as a whole, and every other
     * device of the user would be signed out with this one.
     */
    fun signOut(last: Boolean) {
        if (last && refreshToken.isNotEmpty()) http("POST", REVOKE, null, FORM, "token=${encode(refreshToken)}".toByteArray())
        refreshToken = ""
        account = ""
        access = ""
    }

    private class Answer(val status: Int, val data: ByteArray)

    /** The status is 0 without an answer. */
    private fun http(method: String, address: String, token: String?, type: String?, body: ByteArray?): Answer = try {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            // The token goes to this address only.
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            // The usual one names the phone.
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) Lyra")
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            if (type != null) connection.setRequestProperty("Content-Type", type)
            if (body != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            Answer(status, (if (status < 400) connection.inputStream else connection.errorStream)?.use { it.readBytes() } ?: ByteArray(0))
        } finally { connection.disconnect() }
    } catch (_: IOException) { Answer(0, ByteArray(0)) }

    private fun token(form: String) {
        val body = form + "&client_id=" + encode(CLIENT) + if (CLIENT_SECRET.isEmpty() || TEST.isNotEmpty()) "" else "&client_secret=" + encode(CLIENT_SECRET)
        val answer = http("POST", TOKEN, null, FORM, body.toByteArray())
        val v = if (answer.status == 200) runCatching { JSONObject(String(answer.data)) }.getOrNull() else null
        if (v == null) {
            Log.w(TAG, "token: ${answer.status} " + runCatching { JSONObject(String(answer.data)).optString("error").take(40) }.getOrDefault(""))
            access = ""
            throw SyncFailure(if (answer.status == 0 || answer.status >= 500) SyncTrouble.OFFLINE else SyncTrouble.SIGNED_OUT)
        }
        access = v.optString("access_token")
        accessUntil = SystemClock.elapsedRealtime() + (v.optLong("expires_in", 3600) - 120) * 1000
        v.optString("refresh_token").let { if (it.isNotEmpty()) refreshToken = it }
        // The user can untick the right on Google's page.
        val scope = v.optString("scope")
        if (scope.isNotEmpty() && "drive.appdata" !in scope) throw SyncFailure(SyncTrouble.SIGNED_OUT)
        if (access.isEmpty()) throw SyncFailure(SyncTrouble.FAILED)
    }

    /** An [Answer] that is fine, or a 404 if [mayMiss]. */
    private fun ask(method: String, path: String, type: String? = null, body: ByteArray? = null, mayMiss: Boolean = false): Answer {
        var answer = Answer(0, ByteArray(0))
        for (turn in 0 until 4) {
            if (access.isEmpty() || SystemClock.elapsedRealtime() > accessUntil) token("grant_type=refresh_token&refresh_token=" + encode(refreshToken))
            answer = http(method, API + path, access, type, body)
            if (answer.status in 200..299 || (mayMiss && answer.status == 404)) return answer
            if (answer.status == 401) {
                access = ""
                if (turn > 0) throw SyncFailure(SyncTrouble.SIGNED_OUT)
                continue
            }
            // Too many requests, or a trouble at Google: once more, a little later.
            val slow = answer.status == 429 || answer.status >= 500 || (answer.status == 403 && "ateLimitExceeded" in String(answer.data))
            if (!slow || turn == 3) break
            Thread.sleep(700L shl turn)
        }
        val status = answer.status
        if (status != 0) Log.w(TAG, "$method: $status")
        val text = String(answer.data)
        throw SyncFailure(when {
            status == 0 || status >= 500 || status == 429 -> SyncTrouble.OFFLINE
            status == 403 && "storageQuotaExceeded" in text -> SyncTrouble.FULL
            status == 403 && "nsufficient" in text -> SyncTrouble.SIGNED_OUT
            else -> SyncTrouble.FAILED
        })
    }

    private fun jsonOf(answer: Answer) = runCatching { JSONObject(String(answer.data)) }.getOrNull() ?: throw SyncFailure(SyncTrouble.FAILED)

    private fun fileOf(v: JSONObject): SyncFile {
        val time = v.optString("modifiedTime")
        return SyncFile(v.optString("id").ifEmpty { throw SyncFailure(SyncTrouble.FAILED) }, v.optString("name"), v.optString("md5Checksum") + "/" + time,
            runCatching { Instant.parse(time).toEpochMilli() }.getOrDefault(0))
    }

    override fun list(): List<SyncFile> {
        val files = mutableListOf<SyncFile>()
        var next = ""
        do {
            val v = jsonOf(ask("GET", "/drive/v3/files?spaces=appDataFolder&pageSize=1000&fields=nextPageToken,files($FIELDS)" + if (next.isEmpty()) "" else "&pageToken=" + encode(next)))
            val list = v.optJSONArray("files") ?: throw SyncFailure(SyncTrouble.FAILED)
            for (i in 0 until list.length()) files += fileOf(list.getJSONObject(i))
            next = v.optString("nextPageToken")
        } while (next.isNotEmpty())
        return files
    }

    override fun read(file: SyncFile) = ask("GET", "/drive/v3/files/${encode(file.id)}?alt=media").data

    override fun write(id: String?, name: String, data: ByteArray): SyncFile {
        if (id != null) {
            val answer = ask("PATCH", "/upload/drive/v3/files/${encode(id)}?uploadType=media&fields=$FIELDS", "application/octet-stream", data, mayMiss = true)
            // If it was removed meanwhile, it is written anew.
            if (answer.status != 404) return fileOf(jsonOf(answer))
        }
        val line = "lyra" + syncHex(syncRandom(12))
        val about = JSONObject().put("name", name).put("parents", org.json.JSONArray().put("appDataFolder"))
        return fileOf(jsonOf(ask("POST", "/upload/drive/v3/files?uploadType=multipart&fields=$FIELDS", "multipart/related; boundary=$line",
            "--$line\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$about\r\n--$line\r\nContent-Type: application/octet-stream\r\n\r\n".toByteArray() +
                data + "\r\n--$line--\r\n".toByteArray())))
    }

    override fun delete(id: String) { ask("DELETE", "/drive/v3/files/${encode(id)}", mayMiss = true) }

    companion object {
        private const val TAG = "LyraSync"
        private const val FIELDS = "id,name,md5Checksum,modifiedTime"
        private const val FORM = "application/x-www-form-urlencoded"

        // The id of Lyra at Google, the same as on Windows. It is no secret, and neither is the "secret" of a program that
        // everybody can take apart, which is why the sign-in has its own proof (PKCE).
        private val CLIENT_ID = BuildConfig.GOOGLE_ID
        private val CLIENT_SECRET = BuildConfig.GOOGLE_SECRET

        // -PsyncServer=http://127.0.0.1:8795 builds a Lyra for tests with tests/sync/drive.py of Lyra for Windows.
        private val TEST = BuildConfig.SYNC_SERVER
        private val CLIENT = if (TEST.isEmpty()) CLIENT_ID else "lyra-test"
        private val SIGN = if (TEST.isEmpty()) "https://accounts.google.com/o/oauth2/v2/auth" else "$TEST/auth"
        private val TOKEN = if (TEST.isEmpty()) "https://oauth2.googleapis.com/token" else "$TEST/token"
        private val REVOKE = if (TEST.isEmpty()) "https://oauth2.googleapis.com/revoke" else "$TEST/revoke"
        private val API = if (TEST.isEmpty()) "https://www.googleapis.com" else TEST

        val isAvailable: Boolean get() = CLIENT.isNotEmpty()

        private fun encode(text: String): String = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
        private fun urlSafe(data: ByteArray): String = Base64.encodeToString(data, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
}
