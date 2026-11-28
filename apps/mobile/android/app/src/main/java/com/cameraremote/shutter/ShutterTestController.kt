package com.cameraremote.shutter

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.cameraremote.camera.SamsungCamera
import com.cameraremote.camera.ShutterPress

internal enum class ShutterResult {
  IDLE, WAITING, PRESSING, SHUTTER_PRESSED, SHUTTER_TAPPED, PHONE_LOCKED, CAMERA_NOT_ACTIVE,
  CAMERA_UNAVAILABLE, SHUTTER_NOT_FOUND, ACTION_REJECTED, ACTION_UNCONFIRMED, SERVICE_DISCONNECTED,
  CANCELLED,
}

// The accessibility service and React Native module call this on the main thread.
internal object ShutterTestController {
  private val handler = Handler(Looper.getMainLooper())
  private var pendingTest: Runnable? = null
  private var watchdog: Runnable? = null
  private var generation = 0
  private val listeners = mutableSetOf<() -> Unit>()

  var service: AccessibilityService? = null
    private set

  var result = ShutterResult.IDLE
    private set

  fun connect(service: AccessibilityService) {
    this.service = service
    notifyListeners()
  }

  fun disconnect(service: AccessibilityService) {
    if (this.service !== service) return
    this.service = null
    if (result == ShutterResult.WAITING || result == ShutterResult.PRESSING) {
      finish(ShutterResult.SERVICE_DISCONNECTED)
    } else {
      notifyListeners()
    }
  }

  fun addListener(listener: () -> Unit) {
    listeners.add(listener)
  }

  fun removeListener(listener: () -> Unit) {
    listeners.remove(listener)
  }

  fun start(activity: Activity) {
    if (pendingTest != null || result == ShutterResult.PRESSING) return
    val connectedService = service
    if (connectedService == null) {
      finish(ShutterResult.SERVICE_DISCONNECTED)
      return
    }
    if (!SamsungCamera.open(activity)) {
      finish(ShutterResult.CAMERA_UNAVAILABLE)
      return
    }

    val testGeneration = ++generation
    val task = Runnable {
      pendingTest = null
      setResult(ShutterResult.PRESSING)
      watchdog = Runnable { finish(ShutterResult.ACTION_UNCONFIRMED) }.also {
        handler.postDelayed(it, GESTURE_TIMEOUT_MS)
      }
      ShutterPress.perform(connectedService) {
        if (generation == testGeneration) finish(it)
      }
    }
    pendingTest = task
    handler.postDelayed(task, TEST_DELAY_MS)
    setResult(ShutterResult.WAITING)
  }

  fun cancel() {
    if (pendingTest != null) finish(ShutterResult.CANCELLED)
  }

  private fun finish(result: ShutterResult) {
    generation += 1
    pendingTest?.let(handler::removeCallbacks)
    watchdog?.let(handler::removeCallbacks)
    pendingTest = null
    watchdog = null
    setResult(result)
  }

  private fun setResult(result: ShutterResult) {
    this.result = result
    Log.i("CameraRemote", "shutterTest=${result.name}")
    notifyListeners()
  }

  private fun notifyListeners() {
    listeners.forEach { it() }
  }

  private const val TEST_DELAY_MS = 4_000L
  private const val GESTURE_TIMEOUT_MS = 2_000L
}
