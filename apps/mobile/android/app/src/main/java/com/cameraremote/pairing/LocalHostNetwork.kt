package com.cameraremote.pairing

import android.annotation.TargetApi
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TetheringInterface
import android.net.TetheringManager
import android.os.Build
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

internal object LocalHostNetwork {
  fun address(context: Context): Inet4Address? {
    val tethered = if (Build.VERSION.SDK_INT >= 36) tetheredWifi(context) else emptySet()
    val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
    val active = interfaces.filter { it.isUp && !it.isLoopback }
    val hotspot = active.filter { it.name in tethered } +
      active.filter { isHotspotInterface(it.name) }
    hotspot.firstNotNullOfOrNull { it.inetAddresses.toList().firstNotNullOfOrNull(::localIpv4) }
      ?.let { return it }

    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
    @Suppress("DEPRECATION")
    return connectivity.allNetworks.firstNotNullOfOrNull { network ->
      connectivity.getLinkProperties(network)?.linkAddresses
        ?.takeIf { connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        ?.firstNotNullOfOrNull { localIpv4(it.address) }
    }
  }

  private fun localIpv4(address: java.net.InetAddress): Inet4Address? =
    (address as? Inet4Address)?.takeIf { it.isSiteLocalAddress }

  private fun isHotspotInterface(name: String): Boolean =
    name.startsWith("ap_") || name.startsWith("softap") ||
      name.matches(Regex("(?:ap|swlan|wlan[1-9])[0-9]*"))

  @TargetApi(36)
  private fun tetheredWifi(context: Context): Set<String> {
    val manager = context.getSystemService(TetheringManager::class.java) ?: return emptySet()
    val addresses = ArrayBlockingQueue<Set<String>>(1)
    val callback = object : TetheringManager.TetheringEventCallback {
      override fun onTetheredInterfacesChanged(interfaces: MutableSet<TetheringInterface>) {
        addresses.offer(interfaces.filter { it.type == TetheringManager.TETHERING_WIFI }
          .map { it.getInterface() }.toSet())
      }
    }
    try {
      manager.registerTetheringEventCallback({ it.run() }, callback)
    } catch (_: SecurityException) {
      return emptySet()
    }
    return try {
      addresses.poll(700, TimeUnit.MILLISECONDS).orEmpty()
    } finally {
      manager.unregisterTetheringEventCallback(callback)
    }
  }
}
