package com.cameraremote.camera

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.PowerManager
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import com.cameraremote.shutter.ShutterResult

internal object ShutterPress {
  fun perform(service: AccessibilityService, complete: (ShutterResult) -> Unit) {
    val power = service.getSystemService(PowerManager::class.java)
    val keyguard = service.getSystemService(KeyguardManager::class.java)
    if (power?.isInteractive != true || keyguard?.isKeyguardLocked != false) {
      complete(ShutterResult.PHONE_LOCKED)
      return
    }

    val root = service.rootInActiveWindow
    if (root == null) {
      complete(ShutterResult.CAMERA_NOT_ACTIVE)
      return
    }
    if (root.packageName?.toString() != SamsungCamera.PACKAGE_NAME || !root.isVisibleToUser) {
      @Suppress("DEPRECATION")
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) root.recycle()
      complete(ShutterResult.CAMERA_NOT_ACTIVE)
      return
    }

    CameraWindow(root).use { window ->
      val shutter = window.findPhotoShutter()
      if (shutter == null) {
        complete(ShutterResult.SHUTTER_NOT_FOUND)
        return
      }

      val click = AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK
      if (shutter.actionList.contains(click) && shutter.performAction(click.id)) {
        complete(ShutterResult.SHUTTER_PRESSED)
        return
      }

      tapShutter(service, shutter, complete)
    }
  }

  private fun tapShutter(
    service: AccessibilityService,
    shutter: AccessibilityNodeInfo,
    complete: (ShutterResult) -> Unit,
  ) {
    val activeWindow = service.rootInActiveWindow
    val sameCameraWindow = activeWindow != null && activeWindow.windowId == shutter.windowId &&
      activeWindow.packageName?.toString() == SamsungCamera.PACKAGE_NAME
    @Suppress("DEPRECATION")
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) activeWindow?.recycle()
    if (!sameCameraWindow || !shutter.refresh() || !shutter.isVisibleToUser) {
      complete(ShutterResult.CAMERA_NOT_ACTIVE)
      return
    }

    val bounds = Rect()
    shutter.getBoundsInScreen(bounds)
    if (bounds.isEmpty || bounds.centerX() < 0 || bounds.centerY() < 0) {
      complete(ShutterResult.ACTION_REJECTED)
      return
    }
    val path = Path().apply { moveTo(bounds.exactCenterX(), bounds.exactCenterY()) }
    val gesture = GestureDescription.Builder()
      .addStroke(GestureDescription.StrokeDescription(path, 0, ViewConfiguration.getTapTimeout().toLong()))
      .build()
    val accepted = service.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
      override fun onCompleted(gestureDescription: GestureDescription) {
        complete(ShutterResult.SHUTTER_TAPPED)
      }

      override fun onCancelled(gestureDescription: GestureDescription) {
        complete(ShutterResult.ACTION_REJECTED)
      }
    }, null)
    if (!accepted) complete(ShutterResult.ACTION_REJECTED)
  }
}
