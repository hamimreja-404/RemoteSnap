package com.cameraremote.pairing

import android.os.SystemClock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import org.json.JSONException
import java.util.concurrent.TimeUnit

internal object RelayDiscovery {
  private const val PORT = 8788
  private const val LISTEN_MS = 3_500L
  private const val RELAY_ID = "camera-remote"
  private val advertisement = Regex("camera-remote/1 ([0-9]{1,5})")
  private val client = OkHttpClient.Builder()
    .callTimeout(800, TimeUnit.MILLISECONDS)
    .followRedirects(false)
    .build()

  fun find(savedAddress: String): HttpUrl? {
    val saved = savedAddress.toHttpUrlOrNull()
    if (saved != null && saved.scheme == "http" && isPrivateIpv4(saved.host) &&
      saved.encodedPath == "/" && saved.query == null && saved.fragment == null &&
      saved.username.isEmpty() && saved.password.isEmpty() && respondsToHealthCheck(saved)) return saved

    return try {
      DatagramSocket(null).use {
        it.reuseAddress = true
        it.bind(InetSocketAddress(PORT))
        listen(it)
      }
    } catch (_: IOException) {
      null
    }
  }

  private fun listen(socket: DatagramSocket): HttpUrl? {
    val deadline = SystemClock.elapsedRealtime() + LISTEN_MS
    val checked = mutableSetOf<HttpUrl>()
    val bytes = ByteArray(128)
    while (checked.size < 4) {
      val remaining = deadline - SystemClock.elapsedRealtime()
      if (remaining <= 0) return null
      socket.soTimeout = remaining.toInt()
      val packet = DatagramPacket(bytes, bytes.size)
      try {
        socket.receive(packet)
      } catch (_: SocketTimeoutException) {
        return null
      }
      val host = packet.address.hostAddress ?: continue
      if (!isPrivateIpv4(host)) continue
      val port = advertisement.matchEntire(String(bytes, 0, packet.length, Charsets.UTF_8))
        ?.groupValues?.get(1)?.toIntOrNull() ?: continue
      if (port !in 1..65535) continue
      val candidate = HttpUrl.Builder().scheme("http").host(host).port(port).build()
      if (checked.add(candidate) && respondsToHealthCheck(candidate)) return candidate
    }
    return null
  }

  private fun respondsToHealthCheck(url: HttpUrl): Boolean = try {
    val request = Request.Builder().url(url.newBuilder().addPathSegment("health").build()).build()
    client.newCall(request).execute().use { response ->
      if (response.isSuccessful) {
        val health = JSONObject(response.peekBody(512).string())
        health.optBoolean("ok") && health.optString("service") == RELAY_ID
      } else {
        false
      }
    }
  } catch (_: IOException) {
    false
  } catch (_: JSONException) {
    false
  }

  private fun isPrivateIpv4(host: String): Boolean {
    val octets = host.split('.').mapNotNull { it.toIntOrNull() }
    if (host.count { it == '.' } != 3 || octets.size != 4 || octets.any { it !in 0..255 }) return false
    return octets[0] == 10 || octets[0] == 192 && octets[1] == 168 ||
      octets[0] == 172 && octets[1] in 16..31 || octets[0] == 169 && octets[1] == 254
  }
}
