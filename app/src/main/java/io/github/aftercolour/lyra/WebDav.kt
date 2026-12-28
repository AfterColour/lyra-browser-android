package io.github.aftercolour.lyra

import android.net.Uri
import android.util.Base64
import android.util.Log
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.IDN
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * A server of the user's choice, spoken to with WebDAV: Nextcloud, ownCloud and many others. Lyra keeps to a folder "Lyra"
 * there and touches nothing else in it but files with names of its own. Only https.
 */
class WebDavDrive : SyncDrive {
    /** Where the folder "Lyra" is, with "/" at the end. */
    var url = ""
    var user = ""
    /** An app password, kept with the key of the synchronization. */
    var password = ""

    val host get() = url.substringAfter("://").substringBefore('/')

    enum class Trouble { BAD_ADDRESS, NOT_SECURE, NO_SERVER, UNTRUSTED, NOT_WEBDAV, WRONG_PASSWORD, NO_FOLDER }

    /**
     * Looks for the files behind what the user has typed (for Nextcloud the plain address is enough) and makes the folder.
     * Null if it went well: only then is it this server from now on.
     */
    fun connect(address: String, newUser: String, newPassword: String): Trouble? {
        val base = addressOf(address)
        if (base == null || newUser.isEmpty() || newPassword.isEmpty()) return Trouble.BAD_ADDRESS
        if (!base.startsWith("https://") && !(TEST.isNotEmpty() && base.startsWith("$TEST/"))) return Trouble.NOT_SECURE
        val next = WebDavDrive()
        next.user = newUser
        next.password = newPassword
        var trouble: Trouble? = Trouble.NO_SERVER
        // As it was typed, then where Nextcloud and ownCloud have the files.
        for (more in listOf("", "remote.php/webdav/")) {
            next.url = base + more
            val status = try { next.send("PROPFIND", "", LOOK_HERE, PROPS).status } catch (e: SSLException) {
                Log.w(TAG, "server: ${e.javaClass.simpleName}")
                return Trouble.UNTRUSTED
            } catch (_: IOException) { return Trouble.NO_SERVER }
            Log.i(TAG, "the server answers $status")
            if (status == 207) { trouble = null; break }
            if (status == 401 || status == 403) trouble = Trouble.WRONG_PASSWORD
            else if (trouble != Trouble.WRONG_PASSWORD) trouble = if (status >= 500) Trouble.NO_SERVER else Trouble.NOT_WEBDAV
        }
        if (trouble != null) return trouble
        val made = try { next.send("MKCOL", FOLDER).status in 200..299 || next.send("PROPFIND", FOLDER, LOOK_HERE, PROPS).status == 207 } catch (_: IOException) { false }
        if (!made) return Trouble.NO_FOLDER
        url = next.url
        user = next.user
        password = next.password
        return null
    }

    fun forget() {
        url = ""
        user = ""
        password = ""
    }

    private fun send(method: String, path: String, headers: String = "", body: ByteArray? = null) = request(method, url + path,
        "Authorization: Basic " + Base64.encodeToString("$user:$password".toByteArray(), Base64.NO_WRAP) + "\r\n" + headers, body)

    /** An [Answer] that is fine, or one of those that [may] be. */
    private fun ask(method: String, path: String, headers: String = "", body: ByteArray? = null, vararg may: Int): Answer {
        var status = 0
        for (turn in 0 until 4) {
            val answer = try { send(method, path, headers, body) } catch (_: IOException) { null }
            status = answer?.status ?: 0
            if (answer != null && (status in 200..299 || status in may)) return answer
            // Busy, or the file is locked for a moment: once more, a little later.
            if (!(status == 423 || status == 429 || (status >= 500 && status != 507)) || turn == 3) break
            Thread.sleep(700L shl turn)
        }
        if (status != 0) Log.w(TAG, "$method: $status")
        throw SyncFailure(when (status) {
            401 -> SyncTrouble.SIGNED_OUT
            507, 413 -> SyncTrouble.FULL
            0, 423, 429 -> SyncTrouble.OFFLINE
            else -> if (status >= 500) SyncTrouble.OFFLINE else SyncTrouble.FAILED
        })
    }

    override fun list(): List<SyncFile> {
        val answer = ask("PROPFIND", FOLDER, "Depth: 1\r\n$XML", PROPS, 404)
        if (answer.status == 404) return emptyList()                       // the folder is made with the next file
        // A page to sign in to some network, for one.
        if (answer.status != 207) throw SyncFailure(SyncTrouble.FAILED)
        val files = runCatching { webDavFiles(answer.data) }.getOrNull() ?: throw SyncFailure(SyncTrouble.FAILED)
        return files.filter { isSyncFile(it.name) }
    }

    override fun read(file: SyncFile) = ask("GET", FOLDER + file.name).data

    override fun write(id: String?, name: String, data: ByteArray): SyncFile {
        val status = ask("PUT", FOLDER + name, BYTES, data, 404, 409).status
        if (status == 404 || status == 409) {                              // somebody has removed the folder
            ask("MKCOL", FOLDER, "", null, 405)
            ask("PUT", FOLDER + name, BYTES, data)
        }
        return SyncFile(name, name, "", System.currentTimeMillis())
    }

    override fun delete(id: String) { ask("DELETE", FOLDER + id, "", null, 404) }

    private companion object {
        const val TAG = "LyraSync"
        const val FOLDER = "Lyra/"
        const val XML = "Content-Type: application/xml; charset=utf-8\r\n"
        const val BYTES = "Content-Type: application/octet-stream\r\n"
        const val LOOK_HERE = "Depth: 0\r\n$XML"
        val PROPS = ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/><d:getetag/>" +
            "<d:getlastmodified/><d:getcontentlength/></d:prop></d:propfind>").toByteArray()
        /** -PsyncServer: the only address that may do without https. */
        val TEST = BuildConfig.SYNC_SERVER

        /** "https://host/path/" from what the user has typed, or null if it cannot be an address. */
        fun addressOf(typed: String): String? {
            val text = typed.trim().let { if ("://" in it) it else "https://$it" }.substringBefore('?').substringBefore('#')
            val scheme = text.substringBefore("://").lowercase()
            val rest = text.substringAfter("://")
            val at = rest.substringBefore('/')
            if (scheme != "https" && scheme != "http" || at.isEmpty() || at.any { it in "@ \\\"<>" }) return null
            val host = runCatching { IDN.toASCII(at) }.getOrNull() ?: return null
            val path = Uri.encode(rest.substring(at.length), "/%:@!$&'()*+,;=~")
            return "$scheme://$host$path".trimEnd('/') + "/"
        }
    }
}

/** The files in an answer to PROPFIND, without the folders. */
fun webDavFiles(xml: ByteArray): List<SyncFile> {
    val files = mutableListOf<SyncFile>()
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
    parser.setInput(ByteArrayInputStream(xml), null)
    val said = mutableMapOf<String, String>()
    var name = ""
    while (parser.next() != XmlPullParser.END_DOCUMENT) when (parser.eventType) {
        XmlPullParser.START_TAG -> {
            name = parser.name
            if (name == "response") said.clear() else if (name == "collection") said[name] = ""
        }
        // What a server does not know about a file it lists again, empty: what is there already stays.
        XmlPullParser.TEXT -> if (parser.text.isNotBlank()) said.putIfAbsent(name, parser.text.trim())
        XmlPullParser.END_TAG -> {
            name = ""
            val file = Uri.decode(said["href"].orEmpty().substringBefore('?').substringBefore('#').substringAfterLast('/'))
            if (parser.name == "response" && "collection" !in said && file.isNotEmpty()) {
                val date = said["getlastmodified"].orEmpty()
                files += SyncFile(file, file, said["getetag"].orEmpty() + "/" + date + "/" + said["getcontentlength"].orEmpty(),
                    runCatching { ZonedDateTime.parse(date, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrDefault(0))
            }
        }
    }
    return files
}

private class Answer(val status: Int, val data: ByteArray)

/**
 * One request on a connection of its own. HttpURLConnection does not know the methods of WebDAV. No redirect is followed: the
 * password goes to this address only. Throws an [IOException] without an answer, an [SSLException] if the server is not the one it says it is.
 */
private fun request(method: String, address: String, headers: String, body: ByteArray?): Answer {
    val secure = address.startsWith("https://")
    val place = address.substringAfter("://").substringBefore('/')
    val path = "/" + address.substringAfter("://").substringAfter('/', "")
    val port = place.substringAfterLast(':', "").takeIf { ']' !in it }?.toIntOrNull()
    val host = if (port == null) place else place.substringBeforeLast(':')
    open(host.trim('[', ']'), port ?: if (secure) 443 else 80, secure).use { socket ->
        socket.soTimeout = 30_000
        val head = "$method $path HTTP/1.1\r\nHost: $place\r\nUser-Agent: Mozilla/5.0 (Linux; Android) Lyra\r\nAccept: */*\r\nConnection: close\r\n" + headers +
            (if (body != null || method == "PUT") "Content-Length: ${body?.size ?: 0}\r\n" else "") + "\r\n"
        socket.getOutputStream().apply {
            write(head.toByteArray() + (body ?: ByteArray(0)))
            flush()
        }
        return answerOf(BufferedInputStream(socket.getInputStream()))
    }
}

private fun open(host: String, port: Int, secure: Boolean): Socket {
    var why: IOException? = null
    gate()
    for (at in InetAddress.getAllByName(host).take(4)) {
        val plain = Socket()
        try {
            plain.connect(InetSocketAddress(at, port), 10_000)
            if (!secure) return plain
            plain.soTimeout = 15_000
            val socket = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, host, port, true) as SSLSocket
            // Without this only the certificate would be looked at, not whose it is.
            socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            socket.startHandshake()
            return socket
        } catch (e: IOException) {
            plain.close()
            if (e is SSLException) throw e
            why = e
        }
    }
    throw why ?: IOException("no address")
}

private const val MOST = 64 shl 20

private fun answerOf(from: InputStream): Answer {
    fun line(): String {
        val out = StringBuilder()
        while (true) {
            val c = from.read()
            if (c < 0 || out.length > 16_000) throw IOException("cut off")
            if (c == '\n'.code) return out.toString().trimEnd('\r')
            out.append(c.toChar())
        }
    }
    val data = ByteArrayOutputStream()
    fun take(size: Int) {
        if (size < 0 || data.size().toLong() + size > MOST) throw IOException("too long")
        val buffer = ByteArray(16_384)
        var left = size
        while (left > 0) {
            val n = from.read(buffer, 0, minOf(left, buffer.size))
            if (n < 0) throw IOException("cut off")
            data.write(buffer, 0, n)
            left -= n
        }
    }
    while (true) {
        val first = line().split(' ')
        val status = first.getOrNull(1)?.toIntOrNull()
        if (!first[0].startsWith("HTTP/1.") || status == null) throw IOException("not HTTP")
        val headers = mutableMapOf<String, String>()
        while (true) {
            val header = line()
            if (header.isEmpty()) break
            if (headers.size > 200) throw IOException("too long")
            headers[header.substringBefore(':').trim().lowercase()] = header.substringAfter(':', "").trim()
        }
        if (status < 200) continue                          // there is more to come
        val length = headers["content-length"]
        if (status == 204 || status == 304) Unit
        else if (headers["transfer-encoding"].orEmpty().lowercase().endsWith("chunked")) while (true) {
            val size = line().substringBefore(';').trim().toIntOrNull(16) ?: throw IOException("not HTTP")
            if (size == 0) break
            take(size)
            line()
        }
        else if (length != null) take(length.toIntOrNull() ?: throw IOException("too long"))
        else {
            val buffer = ByteArray(16_384)
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                if (data.size() + n > MOST) throw IOException("too long")
                data.write(buffer, 0, n)
            }
        }
        return Answer(status, data.toByteArray())
    }
}
