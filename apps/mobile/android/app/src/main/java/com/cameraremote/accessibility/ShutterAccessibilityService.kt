package com.cameraremote.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import com.cameraremote.pairing.PairingSession
import com.cameraremote.shutter.ShutterTestController

class ShutterAccessibilityService : AccessibilityService() {
  override fun onServiceConnected() {
    super.onServiceConnected()
    ShutterTestController.connect(this)
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

  override fun onInterrupt() {
    ShutterTestController.cancel()
  }

  override fun onUnbind(intent: Intent?): Boolean {
    ShutterTestController.disconnect(this)
    PairingSession.serviceDisconnected(this)
    return super.onUnbind(intent)
  }

  override fun onDestroy() {
    ShutterTestController.disconnect(this)
    PairingSession.serviceDisconnected(this)
    super.onDestroy()
  }
}
