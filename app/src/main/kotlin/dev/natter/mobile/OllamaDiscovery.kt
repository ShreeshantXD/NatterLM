package dev.natter.mobile

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URL

data class DiscoveredOllama(val endpoint: String, val modelCount: Int)

private data class WifiAddress(val network: Network, val address: Inet4Address, val prefixLength: Int)

@Suppress("DEPRECATION")
private fun wifiAddresses(context: Context): List<WifiAddress> {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    return connectivity.allNetworks
        .filter { network -> connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        .flatMap { network ->
            connectivity.getLinkProperties(network)?.linkAddresses.orEmpty().mapNotNull { link ->
                val address = link.address as? Inet4Address ?: return@mapNotNull null
                WifiAddress(network, address, link.prefixLength)
            }
        }
        .distinctBy { "${it.address.hostAddress}/${it.prefixLength}" }
}

/** This phone's own address, which the laptop's firewall can be opened for. Null without Wi-Fi. */
internal fun phoneWifiAddress(context: Context): String? = wifiAddresses(context).firstOrNull()?.address?.hostAddress

/** Searches only the connected Wi-Fi subnet, and only Ollama's default HTTP port. */
suspend fun discoverOllamaOnWifi(context: Context): List<DiscoveredOllama> = withContext(Dispatchers.IO) {
    val addresses = wifiAddresses(context)
    if (addresses.isEmpty()) throw IOException("Connect your phone to Wi-Fi, then search again.")

    val candidates = addresses.flatMap(::hostsInSubnet).distinctBy { "${it.first}/${it.second}" }
    val limiter = Semaphore(24)
    coroutineScope {
        candidates.map { (network, address) ->
            async {
                limiter.withPermit { probeOllama(network, address) }
            }
        }.awaitAll().filterNotNull().distinctBy { it.endpoint }
    }
}

private fun hostsInSubnet(link: WifiAddress): List<Pair<Network, Inet4Address>> {
    val count = if (link.prefixLength in 0..32) 1L shl (32 - link.prefixLength) else 0L
    if (count == 0L || count > 512L) {
        throw IOException("This Wi-Fi network is too large for automatic search. Enter your laptop's IP address instead.")
    }

    val current = link.address.toUnsignedLong()
    val mask = if (link.prefixLength == 0) 0L else (0xFFFF_FFFFL shl (32 - link.prefixLength)) and 0xFFFF_FFFFL
    val network = current and mask
    val broadcast = network or (mask xor 0xFFFF_FFFFL)
    val firstHost = if (link.prefixLength >= 31) network else network + 1
    val endExclusive = if (link.prefixLength >= 31) broadcast + 1 else broadcast

    return (firstHost until endExclusive)
        .filter { it != current }
        .map { value -> link.network to InetAddress.getByAddress(value.toIpv4Bytes()) as Inet4Address }
}

private fun probeOllama(network: Network, address: Inet4Address): DiscoveredOllama? {
    val endpoint = "http://${address.hostAddress}:11434"
    val connection = try {
        (network.openConnection(URL("$endpoint/api/tags")) as HttpURLConnection).apply {
            connectTimeout = 450
            readTimeout = 450
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
        }
    } catch (_: Exception) {
        return null
    }

    return try {
        if (connection.responseCode !in 200..299) return null
        val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val models = JSONObject(body).optJSONArray("models") ?: JSONArray()
        DiscoveredOllama(endpoint, models.length())
    } catch (_: Exception) {
        null
    } finally {
        connection.disconnect()
    }
}

private fun Inet4Address.toUnsignedLong(): Long = address.fold(0L) { result, byte -> (result shl 8) or (byte.toLong() and 0xFF) }

private fun Long.toIpv4Bytes(): ByteArray = byteArrayOf(
    (this shr 24).toByte(),
    (this shr 16).toByte(),
    (this shr 8).toByte(),
    toByte(),
)
