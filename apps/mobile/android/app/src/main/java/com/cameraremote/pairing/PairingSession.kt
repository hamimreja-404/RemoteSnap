package com.cameraremote.pairing

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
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
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

internal object PairingSession {
  private val handler = Handler(Looper.getMainLooper())
  private val client = OkHttpClient.Builder()
    .connectTimeout(6, TimeUnit.SECONDS)
    .pingInterval(5, TimeUnit.SECONDS)
    .build()
  private val listeners = mutableSetOf<() -> Unit>()
  private var socket: WebSocket? = null
  private var discoveryId: String? = null
  private var preferences: SharedPreferences? = null
  private var previewId: String? = null
  private var previewService: PreviewCaptureService? = null
  private var service: AccessibilityService? = null
  private var currentLease: Pair<String, Long>? = null
  private var previousLease: Pair<String, Long>? = null
  private var openedAt = 0L
  private var shotId: String? = null
  private var lastShotId: String? = null
  private var countdown: Runnable? = null
  private val tick = Runnable { refreshReadiness() }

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
    check(ShutterTestController.service != null) { "Enable the shutter test service first." }
    if (discoveryId != null || socket != null) return
    val relayPreferences = relayPreferences(context)
    val savedAddress = relayPreferences.getString(LAST_RELAY_ADDRESS, "").orEmpty()
    val requestId = UUID.randomUUID().toString()
    discoveryId = requestId
    setState("discovering")
    Thread({
      val base = RelayDiscovery.find(savedAddress)
      handler.post {
        if (discoveryId != requestId) return@post
        discoveryId = null
        if (base == null) {
          setState("relayNotFound")
        } else {
          connect(relayPreferences, base)
        }
      }
    }, "CameraRelayDiscovery").start()
  }

  private fun connect(relayPreferences: SharedPreferences, base: HttpUrl) {
    preferences = relayPreferences
    address = base.toString().trimEnd('/')
    setState("connecting")
    val request = Request.Builder().url(base.newBuilder().addPathSegment("socket").build()).build()
    socket = client.newWebSocket(request, object : WebSocketListener() {
      override fun onOpen(webSocket: WebSocket, response: Response) {
        handler.post { if (socket === webSocket) send("create") }
      }

      override fun onMessage(webSocket: WebSocket, text: String) {
        handler.post {
          if (socket !== webSocket) return@post
          val message = runCatching { JSONObject(text) }.getOrNull() ?: return@post
          receive(message)
        }
      }

      override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(1000, null)
        handler.post { if (socket === webSocket) end("ended") }
      }

      override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        response?.close()
        handler.post {
          if (socket === webSocket) {
            Log.i("CameraRemote", "Pairing relay connection failed", t)
            end("disconnected")
          }
        }
      }
    })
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
    send("approve")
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

  fun expectsPreview(id: String): Boolean = previewId == id && socket != null

  fun attachPreview(id: String, captureService: PreviewCaptureService) {
    if (!expectsPreview(id)) {
      captureService.stopVideo()
      return
    }
    previewService = captureService
    if (state == "ready") captureService.startVideo()
  }

  fun sendPreviewSignal(id: String, message: JSONObject) {
    if (expectsPreview(id)) socket?.send(message.toString())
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
      ShutterTestController.service == null && (socket != null || discoveryId != null)) end("ended")
  }

  fun end(nextState: String = "idle") {
    val connection = socket
    socket = null
    discoveryId = null
    previewId = null
    previewService?.stopVideo()
    previewService = null
    previewStatus = "off"
    handler.removeCallbacks(tick)
    countdown?.let(handler::removeCallbacks)
    countdown = null
    service = null
    preferences = null
    currentLease = null
    previousLease = null
    shotId = null
    lastShotId = null
    code = ""
    qr = ""
    connection?.close(1000, "Session ended")
    setState(nextState)
  }

  private fun receive(message: JSONObject) {
    when (message.optString("type")) {
      "created" -> {
        code = message.optString("code")
        qr = message.optString("qr")
        setState(if (state == "approval") "approval" else "waiting")
      }
      "joined" -> setState("approval")
      "ended" -> end("ended")
      "takePhoto" -> takePhoto(message.optString("id"), message.optString("lease"), message.optInt("delaySeconds"))
      "answer", "ice" -> previewService?.receive(message)
      "previewState" -> if (message.optString("status") == "unavailable") {
        previewId?.let { previewEnded(it, "unavailable") }
      }
    }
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
        preferences?.edit()?.putString(LAST_RELAY_ADDRESS, address)?.apply()
        setState("ready")
      }
      if (currentLease?.let { now - it.second >= 1_500 } != false) {
        previousLease = currentLease
        currentLease = UUID.randomUUID().toString() to now
      }
      send("ready", "lease" to currentLease!!.first)
      previewService?.startVideo()
    }
    handler.postDelayed(tick, 700)
  }

  private fun takePhoto(id: String, lease: String, delaySeconds: Int) {
    val connectedService = service ?: return
    if (state != "ready" || id.isBlank() || shotId != null || lastShotId == id) return
    if (delaySeconds != 0 && delaySeconds != 3) return
    val now = SystemClock.elapsedRealtime()
    if (listOfNotNull(currentLease, previousLease).none { it.first == lease && now - it.second < 3_500 }) {
      send("result", "id" to id, "result" to "STALE_REQUEST")
      return
    }

    shotId = id
    lastShotId = id
    if (delaySeconds == 0) {
      fireShutter(id, connectedService)
      return
    }

    val due = now + delaySeconds * 1_000L
    val countdownTask = object : Runnable {
      override fun run() {
        if (shotId != id || state != "ready" || service !== connectedService) return
        val remaining = due - SystemClock.elapsedRealtime()
        if (remaining <= 0) {
          countdown = null
          send("countdown", "id" to id, "seconds" to 0)
          fireShutter(id, connectedService)
          return
        }
        val seconds = (remaining + 999) / 1_000
        send("countdown", "id" to id, "seconds" to seconds.toInt())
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
        Log.i("CameraRemote", "remoteShutter=${result.name}")
        send("result", "id" to id, "result" to result.name)
      }
    }
    val deadline = Runnable { complete(ShutterResult.ACTION_UNCONFIRMED) }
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
    socket?.send(message.toString())
  }

  private fun setState(value: String) {
    state = value
    listeners.forEach { it() }
  }

  private fun setPreviewStatus(value: String) {
    previewStatus = value
    listeners.forEach { it() }
  }

  private fun relayPreferences(context: Context): SharedPreferences =
    context.getSharedPreferences("camera_remote_pairing", Context.MODE_PRIVATE)

  private const val LAST_RELAY_ADDRESS = "last_relay_address"
  const val PREVIEW_REQUEST_CODE = 8472
}
