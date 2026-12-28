package io.github.aftercolour.lyra

import android.net.InetAddresses
import java.net.InetAddress
import java.util.Base64

/** What a WireGuard file says: the .conf files that VPN services give out. */
class WireGuard private constructor(private val own: Map<String, List<String>>, private val peer: Map<String, List<String>>, val comments: String) {
    private fun list(from: Map<String, List<String>>, name: String) = from[name].orEmpty().flatMap { it.split(',') }.map(String::trim).filter(String::isNotEmpty)

    /** The addresses in the tunnel, each with the length of its prefix. */
    val addresses: List<Pair<InetAddress, Int>> = list(own, "address").mapNotNull(::network)
    /** Without one in the file, names would be looked up outside of the tunnel. */
    val dns: List<InetAddress> = list(own, "dns").mapNotNull(::address).ifEmpty { listOfNotNull(address("1.1.1.1")) }
    val mtu: Int = own["mtu"]?.last()?.toIntOrNull()?.takeIf { it in 1280..9000 } ?: 1280
    val endpoint: String = peer["endpoint"]?.last().orEmpty()
    val host: String get() = endpoint.substringBeforeLast(':').removeSurrounding("[", "]")
    val port: Int get() = endpoint.substringAfterLast(':', "").toIntOrNull() ?: 0
    val publicKey: String = peer["publickey"]?.last().orEmpty()
    private val privateKey = own["privatekey"]?.last().orEmpty()
    private val sharedKey = peer["presharedkey"]?.last()
    private val allowed = list(peer, "allowedips").mapNotNull(::network).ifEmpty { listOf("0.0.0.0/0", "::/0").mapNotNull(::network) }

    /** AmneziaWG has files of the same kind for a protocol of its own. */
    val isAmnezia = listOf("jc", "s1", "h1").any { it in own }
    val isUsable = !isAmnezia && isKey(privateKey) && isKey(publicKey) && (sharedKey == null || isKey(sharedKey)) &&
        port in 1..65535 && host.isNotEmpty() && host.none { it in " $%/" } && addresses.isNotEmpty()

    /** In seconds, how long the tunnel may be silent. */
    val keepalive: Int = peer["persistentkeepalive"]?.last()?.toIntOrNull()?.takeIf { it in 1..65535 } ?: 25

    /**
     * The same for WireGuard itself, with the address of the server. It leaves [keepalive] to [Vpn]: WireGuard would call the
     * server at once, before its socket is let out of the tunnel, and again only after five seconds.
     */
    fun settings(server: InetAddress): String = buildString {
        append("private_key=").append(hex(privateKey)).append("\nreplace_peers=true\npublic_key=").append(hex(publicKey))
        for ((address, length) in allowed) append("\nallowed_ip=").append(address.hostAddress).append('/').append(length)
        val ip = server.hostAddress.orEmpty()
        append("\nendpoint=").append(if (':' in ip) "[$ip]" else ip).append(':').append(port)
        if (sharedKey != null) append("\npreshared_key=").append(hex(sharedKey))
        append('\n')
    }

    companion object {
        /** Null for a text that has nothing of such a file. */
        fun read(text: String): WireGuard? {
            val own = mutableMapOf<String, MutableList<String>>()
            val peer = mutableMapOf<String, MutableList<String>>()
            val comments = StringBuilder()
            var section: MutableMap<String, MutableList<String>>? = null
            var peers = 0
            for (whole in text.removePrefix("\uFEFF").lineSequence()) {
                if ('#' in whole) comments.append(whole.substringAfter('#')).append('\n')
                val line = whole.substringBefore('#').trim()
                when {
                    line.equals("[Interface]", true) -> section = own
                    // Only the first one: the files of VPN services have no more.
                    line.equals("[Peer]", true) -> section = if (peers++ == 0) peer else null
                    line.startsWith("[") -> section = null
                    '=' in line -> section?.getOrPut(line.substringBefore('=').trim().lowercase()) { mutableListOf() }?.add(line.substringAfter('=').trim())
                }
            }
            return if (own.isEmpty() || peer.isEmpty()) null else WireGuard(own, peer, comments.toString())
        }

        fun address(text: String): InetAddress? = if (InetAddresses.isNumericAddress(text)) InetAddresses.parseNumericAddress(text) else null

        private fun network(text: String): Pair<InetAddress, Int>? {
            val address = address(text.substringBefore('/')) ?: return null
            val most = address.address.size * 8
            val length = if ('/' in text) text.substringAfter('/').toIntOrNull()?.takeIf { it in 0..most } ?: return null else most
            return address to length
        }

        private fun bytes(key: String) = runCatching { Base64.getDecoder().decode(key) }.getOrNull()
        private fun isKey(key: String) = bytes(key)?.size == 32
        private fun hex(key: String) = checkNotNull(bytes(key)).joinToString("") { "%02x".format(it) }
    }
}

// ---- the place of a server

// The main city of the countries with several time zones.
private val MAIN = mapOf("AU" to "Australia/Sydney", "BR" to "America/Sao_Paulo", "CA" to "America/Toronto", "ES" to "Europe/Madrid",
    "ID" to "Asia/Jakarta", "MX" to "America/Mexico_City", "PT" to "Europe/Lisbon", "RU" to "Europe/Moscow")
private val WEST = setOf("CA", "WA", "OR", "NV")
private val MIDDLE = setOf("TX", "IL", "MO", "MN", "WI", "TN", "LA", "OK", "KS", "IA", "NE", "AL", "MS", "AR")
private val MOUNTAIN = setOf("CO", "UT", "NM", "MT", "WY", "ID")

private fun zoneOf(country: String, state: String, places: List<Place>): String? = when {
    country == "US" -> when (state) {
        "AZ" -> "America/Phoenix"
        in WEST -> "America/Los_Angeles"
        in MIDDLE -> "America/Chicago"
        in MOUNTAIN -> "America/Denver"
        else -> "America/New_York"
    }
    else -> MAIN[country] ?: places.find { it.country == country }?.zone
}

private fun guessZone(text: String, anyCase: Boolean, places: List<Place>): String? {
    val words = text.split(Regex("[^A-Za-z]+")).filter(String::isNotEmpty)
    val flat = words.joinToString(" ", " ", " ") { it.lowercase() }
    fun has(name: String) = name.length > 3 && " ${name.lowercase()} " in flat
    // A city by its English name, as in "Windscribe-Amsterdam", or a country, as in "AirVPN_Netherlands".
    places.find { has(it.zone.substringAfterLast('/').replace('_', ' ')) }?.let { return it.zone }
    places.find { has(it.english) }?.let { return zoneOf(it.country, "", places) }
    words.forEachIndexed { i, word ->
        if (word.length != 2 || (word != word.uppercase() && !(anyCase && i == 0))) return@forEachIndexed
        val country = word.uppercase().let { if (it == "UK") "GB" else it }
        zoneOf(country, words.getOrNull(i + 1).orEmpty().uppercase(), places)?.let { return it }
    }
    return null
}

/**
 * The time zone of the city where the server is, or "". VPN services name it in the name of the file, in a comment or in the
 * address: "wg-NL-12.conf", "# US-CA#38", "se-mma-wg-001.conf", "nl1.wg.example.net".
 */
fun zoneOfServer(name: String, conf: WireGuard, places: List<Place>): String {
    // Small letters count only where the word cannot be an ordinary one, as in "my-vpn" or "to-office".
    val isServer = "-wg-" in name.lowercase() || name.getOrNull(2)?.isDigit() == true
    return guessZone(name, isServer, places) ?: guessZone(conf.comments, false, places)
        ?: conf.host.takeIf { WireGuard.address(it) == null && it.count { c -> c == '.' } >= 2 && it.length > 2 && !it[2].isLetter() }
            ?.let { guessZone(it.substringBefore('.'), true, places) } ?: ""
}
