package com.cameraremote.react

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import com.cameraremote.BuildConfig
import com.cameraremote.accessibility.ShutterAccessibilityService
import com.cameraremote.pairing.PairingSession
import com.cameraremote.shutter.ShutterTestController
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.UiThreadUtil
import com.facebook.react.bridge.WritableMap

internal class ShutterTestModule(context: ReactApplicationContext) : NativeShutterTestSpec(context) {
  private val onChange: () -> Unit = {
    if (reactApplicationContext.hasActiveReactInstance()) emitOnStatusChanged(status())
  }

  override fun getName(): String = NAME

  override fun initialize() {
    super.initialize()
    UiThreadUtil.runOnUiThread {
      ShutterTestController.addListener(onChange)
      PairingSession.addListener(onChange)
    }
  }

  override fun invalidate() {
    UiThreadUtil.runOnUiThread {
      ShutterTestController.removeListener(onChange)
      PairingSession.removeListener(onChange)
    }
    super.invalidate()
  }

  override fun getStatus(promise: Promise) = onMain {
    promise.resolve(status())
  }

  override fun openAccessibilitySettings(promise: Promise) = onMain {
    val activity = reactApplicationContext.currentActivity
    if (!BuildConfig.ENABLE_SHUTTER_TEST || activity == null) {
      promise.reject("SETTINGS_UNAVAILABLE", "Could not open Accessibility settings.")
      return@onMain
    }
    try {
      activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
      promise.resolve(null)
    } catch (_: ActivityNotFoundException) {
      promise.reject("SETTINGS_UNAVAILABLE", "Open Accessibility settings on your phone.")
    }
  }

  override fun startTest(promise: Promise) = onMain {
    val activity = reactApplicationContext.currentActivity
    if (!BuildConfig.ENABLE_SHUTTER_TEST || activity == null || !activity.hasWindowFocus()) {
      promise.reject("TEST_UNAVAILABLE", "Open RemoteSnap to run the shutter test.")
      return@onMain
    }
    ShutterTestController.start(activity)
    promise.resolve(null)
  }

  override fun cancelTest(promise: Promise) = onMain {
    ShutterTestController.cancel()
    promise.resolve(null)
  }

  override fun startPairing(promise: Promise) = pairing(promise) {
    val activity = checkNotNull(reactApplicationContext.currentActivity)
    check(activity.hasWindowFocus()) { "Open RemoteSnap to start a local session." }
    PairingSession.start(activity)
  }

  override fun approvePairing(promise: Promise) = pairing(promise) {
    val activity = checkNotNull(reactApplicationContext.currentActivity)
    check(activity.hasWindowFocus()) { "Open RemoteSnap to approve the connection." }
    PairingSession.approve(activity)
  }

  override fun approvePairingWithPreview(promise: Promise) = pairing(promise) {
    val activity = checkNotNull(reactApplicationContext.currentActivity)
    check(activity.hasWindowFocus()) { "Open RemoteSnap to share the preview." }
    PairingSession.requestPreview(activity)
  }

  override fun endPairing(promise: Promise) = pairing(promise) {
    PairingSession.end()
  }

  private fun pairing(promise: Promise, action: () -> Unit) = onMain {
    if (!BuildConfig.ENABLE_SHUTTER_TEST) {
      promise.reject("PAIRING_UNAVAILABLE", "Pairing is available in the test build.")
      return@onMain
    }
    try {
      action()
      promise.resolve(null)
    } catch (e: IllegalArgumentException) {
      promise.reject("PAIRING_ADDRESS", e.message)
    } catch (e: IllegalStateException) {
      promise.reject("PAIRING_STATE", e.message)
    }
  }

  private fun onMain(action: () -> Unit) {
    UiThreadUtil.runOnUiThread { action() }
  }

  private fun status(): WritableMap = Arguments.createMap().apply {
    putBoolean("available", BuildConfig.ENABLE_SHUTTER_TEST)
    putString("service", serviceStatus())
    putString("result", ShutterTestController.result.name)
    putString("pairingState", PairingSession.state)
    putString("pairingCode", PairingSession.code)
    putString("pairingQr", PairingSession.qr)
    putString("previewStatus", PairingSession.previewStatus)
    putString("pairingAddress", PairingSession.address)
  }

  private fun serviceStatus(): String {
    if (ShutterTestController.service != null) return "ready"
    val manager = reactApplicationContext.getSystemService(AccessibilityManager::class.java)
    val isEnabled = manager?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
      ?.any { it.resolveInfo.serviceInfo.name == ShutterAccessibilityService::class.java.name } == true
    return if (isEnabled) "connecting" else "disabled"
  }

  companion object {
    const val NAME = "NativeShutterTest"
  }
}
