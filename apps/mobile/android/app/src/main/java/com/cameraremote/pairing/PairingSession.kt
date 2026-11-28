package com.cameraremote.pairing

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.cameraremote.camera.SamsungCamera
import com.cameraremote.camera.ShutterPress
import com.cameraremote.preview.PreviewCaptureService
import com.cameraremote.shutter.ShutterResult
import com.cameraremote.shutter.ShutterTestController
import org.json.JSONObject
import java.util.UUID

internal object PairingSession {
  private val handler = Handler(Looper.getMainLooper())
  private val listeners = mutableSetOf<() -> Unit>()
  private var hostContext: Context? = null
  private var hostId: String? = null
  private var host: LocalRemoteServer? = null
  private var remote: RemoteBrowser? = null
  private var inviteToken = ""
  private var codeAttempts = 0
  private var previewId: String? = null
  private var previewService: PreviewCaptureService? = null
  private var service: AccessibilityService? = null
  private var openedAt = 0L
  private var shotId: String? = null
  private var nextShot = 0L
  private var countdown: Runnable? = null
  private var shotWatchdog: Runnable? = null
  private val tick = Runnable { refreshReadiness() }
  private val expiry = Runnable { end("ended") }

  var state = "idle"
    private set
  var code = ""
    private set
  var qr = ""
    private set
  var address = ""
    private set
  var previewStatus = "off"
    private set

  fun addListener(listener: () -> Unit) { listeners.add(listener) }
  fun removeListener(listener: () -> Unit) { listeners.remove(listener) }

  fun start(context: Context) {
    check(ShutterTestController.service != null) { "Enable shutter access first." }
    if (hostId != null) return
    val application = context.applicationContext
    val id = UUID.randomUUID().toString()
    hostContext = application
    hostId = id
    setState("starting")
    val intent = Intent(application, RemoteSessionService::class.java)
      .putExtra(RemoteSessionService.EXTRA_REQUEST, id)
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) application.startForegroundService(intent)
      else application.startService(intent)
    } catch (error: RuntimeException) {
      Log.w("CameraRemote", "Could not open the local session service", error)
      end("hostUnavailable")
    }
  }

  fun expectsHost(id: String): Boolean = hostId == id

  fun hostReady(id: String, server: LocalRemoteServer, base: String, code: String, token: String, qr: String) {
    if (!expectsHost(id)) {
      server.close()
      return
    }
    host = server
    address = base
    this.code = code
    inviteToken = token
    this.qr = qr
    handler.postDelayed(expiry, 10 * 60_000L)
    setState("waiting")
  }

  fun hostFailed(id: String, reason: String) {
    if (expectsHost(id)) end(reason)
  }

  fun hostStopped(id: String) {
    if (expectsHost(id)) end("ended")
  }

  fun onBrowserDisconnected(id: String, browser: RemoteBrowser) {
    if (expectsHost(id) && remote === browser) end("disconnected")
  }

  fun approve(activity: Activity) {
    check(state == "approval") { "Wait for the browser to connect first." }
    service = ShutterTestController.service
    check(service != null) { "Enable the shutter test service first." }
    val cameraService = checkNotNull(service)
    if (!cameraIsActive(cameraService) && !SamsungCamera.open(activity)) {
      end("cameraUnavailable")
      return
    }
    send("state", "state" to "opening")
    send("previewState", "status" to if (previewId == null) "off" else "starting")
    openedAt = SystemClock.elapsedRealtime()
    setState("opening")
    handler.postDelayed(tick, 500)
  }

  @Suppress("DEPRECATION")
  fun requestPreview(activity: Activity) {
    check(state == "approval" && previewId == null) { "Wait for the browser to connect first." }
    val manager = checkNotNull(activity.getSystemService(MediaProjectionManager::class.java))
    previewId = UUID.randomUUID().toString()
    setPreviewStatus("permission")
    try {
      activity.startActivityForResult(manager.createScreenCaptureIntent(), PREVIEW_REQUEST_CODE)
    } catch (e: RuntimeException) {
      previewId = null
      setPreviewStatus("unavailable")
      throw IllegalStateException("Android could not open screen sharing.", e)
    }
  }

  fun onPreviewConsent(activity: Activity, result: Int, data: Intent?) {
    val id = previewId ?: return
    if (state != "approval" || previewStatus != "permission") return
    if (result != Activity.RESULT_OK || data == null) {
      previewEnded(id, "denied")
      return
    }
    try {
      PreviewCaptureService.start(activity, id, data)
      setPreviewStatus("starting")
      approve(activity)
    } catch (e: RuntimeException) {
      Log.w("CameraRemote", "Could not prepare the preview", e)
      previewEnded(id, "unavailable")
    }
  }

  fun expectsPreview(id: String): Boolean = previewId == id && remote != null

  fun attachPreview(id: String, captureService: PreviewCaptureService) {
    if (!expectsPreview(id)) {
      captureService.stopVideo()
      return
    }
    previewService = captureService
    if (state == "ready") captureService.startVideo()
  }

  fun sendPreviewSignal(id: String, message: JSONObject) {
    if (expectsPreview(id)) remote?.send(message)
  }

  fun previewEnded(id: String, status: String) {
    if (!expectsPreview(id)) return
    previewId = null
    val captureService = previewService
    previewService = null
    captureService?.stopVideo()
    if (state == "opening" || state == "ready") send("previewState", "status" to status)
    setPreviewStatus(status)
  }

  fun serviceDisconnected(service: AccessibilityService) {
    if (this.service === service ||
      ShutterTestController.service == null && hostId != null) end("ended")
  }

  fun end(nextState: String = "idle") {
    val connection = remote
    remote = null
    hostId = null
    previewId = null
    previewService?.stopVideo()
    previewService = null
    previewStatus = "off"
    handler.removeCallbacks(tick)
    handler.removeCallbacks(expiry)
    countdown?.let(handler::removeCallbacks)
    countdown = null
    shotWatchdog?.let(handler::removeCallbacks)
    shotWatchdog = null
    service = null
    shotId = null
    nextShot = 0L
    inviteToken = ""
    codeAttempts = 0
    code = ""
    qr = ""
    address = ""
    connection?.send(JSONObject().put("type", "ended"))
    connection?.close()
    host?.close()
    host = null
    hostContext?.let { it.stopService(Intent(it, RemoteSessionService::class.java)) }
    hostContext = null
    setState(nextState)
  }

  fun onBrowserMessage(id: String, browser: RemoteBrowser, message: JSONObject) {
    if (!expectsHost(id) || !browser.connected) return
    val type = message.optString("type")
    if (browser !== remote) {
      if (type == "join") join(browser, message.opt("invite") as? String)
      return
    }
    if (type == "end") {
      end("ended")
      return
    }
    if (state != "opening" && state != "ready") return
    when (type) {
      "takePhoto" -> when (message.opt("delaySeconds")) {
        null, 0 -> takePhoto(0)
        3 -> takePhoto(3)
        else -> Unit
      }
      "answer" -> if (((message.opt("sdp") as? String)?.length ?: 0) in 1..48_000) {
        previewService?.receive(message)
      }
      "ice" -> if (((message.opt("candidate") as? String)?.length ?: 0) in 1..4_000 &&
        ((message.opt("mid") as? String)?.length ?: -1) in 0..64 &&
        (message.opt("index") as? Int ?: -1) in 0..8) {
        previewService?.receive(message)
      }
      "previewState" -> if (message.optString("status") == "unavailable") {
        previewId?.let { previewEnded(it, "unavailable") }
      }
    }
  }

  private fun join(browser: RemoteBrowser, invite: String?) {
    val validInvite = state == "waiting" && invite != null &&
      (invite == inviteToken || (codeAttempts < 12 && invite == code))
    if (!validInvite) {
      if (state == "waiting" && invite?.matches(Regex("[0-9]{6}")) == true && codeAttempts < 12) {
        codeAttempts++
      }
      browser.send(JSONObject().put("type", "rejected"))
      browser.close()
      return
    }
    remote = browser
    inviteToken = ""
    send("state", "state" to "approval")
    setState("approval")
  }

  private fun refreshReadiness() {
    val connectedService = service ?: return
    val now = SystemClock.elapsedRealtime()
    if (!cameraIsActive(connectedService)) {
      if (state == "ready" || now - openedAt > 8_000) {
        end("cameraClosed")
        return
      }
    } else {
      if (state != "ready") {
        setState("ready")
        send("state", "state" to "ready")
      }
      previewService?.startVideo()
    }
    handler.postDelayed(tick, 700)
  }

  private fun takePhoto(delaySeconds: Int) {
    val connectedService = service ?: return
    if (state != "ready" || shotId != null) return
    if (!cameraIsActive(connectedService)) {
      end("cameraClosed")
      return
    }
    val now = SystemClock.elapsedRealtime()
    if (now < nextShot) {
      send("result", "result" to "TRY_AGAIN")
      return
    }

    val id = UUID.randomUUID().toString()
    shotId = id
    send("state", "state" to "busy")
    if (delaySeconds == 0) {
      fireShutter(id, connectedService)
      return
    }

    val due = now + delaySeconds * 1_000L
    val countdownTask = object : Runnable {
      override fun run() {
        if (shotId != id || state != "ready" || service !== connectedService) return
        if (remote?.connected != true) {
          end("disconnected")
          return
        }
        val remaining = due - SystemClock.elapsedRealtime()
        if (remaining <= 0) {
          countdown = null
          send("countdown", "seconds" to 0)
          fireShutter(id, connectedService)
          return
        }
        val seconds = (remaining + 999) / 1_000
        send("countdown", "seconds" to seconds.toInt())
        handler.postDelayed(this, remaining - (seconds - 1) * 1_000)
      }
    }
    countdown = countdownTask
    countdownTask.run()
  }

  private fun fireShutter(id: String, connectedService: AccessibilityService) {
    val complete = { result: ShutterResult ->
      if (shotId == id) {
        shotId = null
        shotWatchdog = null
        nextShot = SystemClock.elapsedRealtime() + 600
        Log.i("CameraRemote", "remoteShutter=${result.name}")
        send("result", "result" to result.name)
      }
    }
    val deadline = Runnable { complete(ShutterResult.ACTION_UNCONFIRMED) }
    shotWatchdog = deadline
    handler.postDelayed(deadline, 2_000)
    ShutterPress.perform(connectedService) {
      handler.removeCallbacks(deadline)
      complete(it)
    }
  }

  private fun cameraIsActive(service: AccessibilityService): Boolean {
    if (service.getSystemService(PowerManager::class.java)?.isInteractive != true ||
      service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false) return false
    val root = service.rootInActiveWindow ?: return false
    val visibleCamera = root.packageName?.toString() == SamsungCamera.PACKAGE_NAME && root.isVisibleToUser
    @Suppress("DEPRECATION")
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) root.recycle()
    return visibleCamera
  }

  private fun send(type: String, vararg values: Pair<String, Any>) {
    val message = JSONObject().put("type", type)
    for ((key, value) in values) message.put(key, value)
    remote?.send(message)
  }

  private fun setState(value: String) {
    state = value
    listeners.forEach { it() }
  }

  private fun setPreviewStatus(value: String) {
    previewStatus = value
    listeners.forEach { it() }
  }

  const val PREVIEW_REQUEST_CODE = 8472
}
