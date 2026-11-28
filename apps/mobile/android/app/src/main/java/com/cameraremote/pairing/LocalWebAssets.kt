package com.cameraremote.pairing

import android.content.res.AssetManager

internal data class WebAsset(val bytes: ByteArray, val contentType: String)

internal object LocalWebAssets {
  fun load(assets: AssetManager): Map<String, WebAsset> = buildMap {
    put("/", WebAsset(assets.open("remote-web/index.html").use { it.readBytes() }, "text/html; charset=utf-8"))
    for (name in assets.list("remote-web/assets").orEmpty()) {
      val path = "/assets/$name"
      put(path, WebAsset(assets.open("remote-web$path").use { it.readBytes() }, contentType(name)))
    }
  }

  private fun contentType(name: String): String = when (name.substringAfterLast('.')) {
    "js" -> "text/javascript; charset=utf-8"
    "css" -> "text/css; charset=utf-8"
    "png" -> "image/png"
    "svg" -> "image/svg+xml"
    "webp" -> "image/webp"
    "woff2" -> "font/woff2"
    else -> "application/octet-stream"
  }
}
