package com.cameraremote.camera

import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

internal class CameraWindow(private val root: AccessibilityNodeInfo) : AutoCloseable {
  private val nodes = collectNodes()

  fun findPhotoShutter(): AccessibilityNodeInfo? {
    val visibleNodes = nodes.filter { it.isVisibleToUser }
    val activeMode = visibleNodes.firstNotNullOfOrNull { node ->
      node.modeLabel().takeIf { node.isSelected || node.isChecked }
    }
    val labeledShutters = visibleNodes.filter { it.isPhotoShutter() && it.hasBounds() }
    val candidates = when {
      activeMode != null && activeMode != "photo" -> emptyList()
      labeledShutters.isNotEmpty() -> labeledShutters
      activeMode == "photo" -> visibleNodes.filter { it.hasShutterId() && it.hasBounds() }
      else -> emptyList()
    }

    // Camera diagnostics contain UI identifiers and known control labels only.
    val controlIds = visibleNodes.mapNotNull { it.viewIdResourceName }
      .filter { it.contains("shutter") || it.contains("capture") }
      .distinct()
      .take(12)
    Log.i(
      "CameraRemote",
      "mode=${activeMode ?: "unknown"} shutterCandidates=${candidates.size} ids=$controlIds",
    )
    return candidates.singleOrNull()
  }

  private fun collectNodes(): List<AccessibilityNodeInfo> {
    val windowNodes = mutableListOf(root)
    var index = 0
    while (index < windowNodes.size && windowNodes.size < MAX_NODES) {
      val node = windowNodes[index++]
      val childLimit = minOf(node.childCount, MAX_NODES - windowNodes.size)
      for (childIndex in 0 until childLimit) {
        node.getChild(childIndex)?.let(windowNodes::add)
      }
    }
    return windowNodes
  }

  @Suppress("DEPRECATION")
  override fun close() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
      nodes.asReversed().forEach { it.recycle() }
    }
  }

  private fun AccessibilityNodeInfo.modeLabel(): String? =
    label(contentDescription)?.takeIf(knownModes::contains)
      ?: label(text)?.takeIf(knownModes::contains)

  private fun AccessibilityNodeInfo.isPhotoShutter(): Boolean =
    label(contentDescription) in photoShutterLabels || label(text) in photoShutterLabels

  private fun AccessibilityNodeInfo.hasShutterId(): Boolean =
    viewIdResourceName?.substringAfterLast('/') in shutterIds

  private fun AccessibilityNodeInfo.hasBounds(): Boolean =
    Rect().also(::getBoundsInScreen).let { !it.isEmpty && it.centerX() >= 0 && it.centerY() >= 0 }

  private fun label(value: CharSequence?): String? =
    value?.toString()?.substringBefore(',')?.trim()?.lowercase(Locale.ROOT)

  private companion object {
    const val MAX_NODES = 300
    val knownModes = setOf(
      "photo", "video", "portrait", "night", "pro", "pro video", "more",
      "panorama", "food", "single take", "slow motion", "hyperlapse",
      "dual rec", "portrait video",
    )
    val photoShutterLabels = setOf(
      "take picture", "take a picture", "take photo", "take a photo", "capture photo", "capture image",
    )
    val shutterIds = setOf("shutter", "shutter_button", "capture_button")
  }
}
