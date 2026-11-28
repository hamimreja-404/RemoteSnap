package com.cameraremote.pairing

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import android.util.Log
import com.cameraremote.R
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.UUID

class RemoteSessionService : Service() {
  private val main = Handler(Looper.getMainLooper())
  private var requestId: String? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val id = intent?.getStringExtra(EXTRA_REQUEST)
    if (id == null || !PairingSession.expectsHost(id)) {
      stopSelf(startId)
      return START_NOT_STICKY
    }
    if (requestId == id) return START_NOT_STICKY
    requestId = id
    try {
      val notification = notification()
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
      } else {
        startForeground(NOTIFICATION_ID, notification)
      }
      Thread({ startHost(id) }, "RemoteSnap-host").start()
    } catch (error: RuntimeException) {
      Log.w("CameraRemote", "Could not keep the local session active", error)
      PairingSession.hostFailed(id, "hostUnavailable")
    }
    return START_NOT_STICKY
  }

  private fun startHost(id: String) {
    var server: LocalRemoteServer? = null
    try {
      val address = LocalHostNetwork.address(this)
      if (address == null) {
        main.post { PairingSession.hostFailed(id, "networkUnavailable") }
        return
      }
      val host = LocalRemoteServer(
        assets = LocalWebAssets.load(assets),
        onMessage = { browser, message -> main.post { PairingSession.onBrowserMessage(id, browser, message) } },
        onDisconnect = { browser -> main.post { PairingSession.onBrowserDisconnected(id, browser) } },
      )
      server = host
      val base = host.bind(address)
      val token = UUID.randomUUID().toString()
      val code = (100_000 + random.nextInt(900_000)).toString()
      val qr = makeQr("$base/#$token")
      main.post { PairingSession.hostReady(id, host, base, code, token, qr) }
    } catch (error: Exception) {
      server?.close()
      Log.w("CameraRemote", "Could not start the local session", error)
      main.post { PairingSession.hostFailed(id, "hostUnavailable") }
    }
  }

  override fun onDestroy() {
    requestId?.let(PairingSession::hostStopped)
    super.onDestroy()
  }

  private fun makeQr(invite: String): String {
    val qr = QRCodeWriter().encode(invite, BarcodeFormat.QR_CODE, 320, 320)
    val pixels = IntArray(qr.width * qr.height) { index ->
      if (qr[index % qr.width, index / qr.width]) Color.BLACK else Color.WHITE
    }
    val bitmap = Bitmap.createBitmap(pixels, qr.width, qr.height, Bitmap.Config.ARGB_8888)
    return try {
      val png = ByteArrayOutputStream()
      check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, png))
      "data:image/png;base64," + Base64.encodeToString(png.toByteArray(), Base64.NO_WRAP)
    } finally {
      bitmap.recycle()
    }
  }

  private fun notification(): Notification {
    val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "Remote shutter", NotificationManager.IMPORTANCE_LOW),
      )
      Notification.Builder(this, CHANNEL_ID)
    } else {
      @Suppress("DEPRECATION")
      Notification.Builder(this)
    }
    return builder.setSmallIcon(android.R.drawable.ic_menu_camera)
      .setContentTitle(getString(R.string.app_name))
      .setContentText("Local remote shutter session")
      .setOngoing(true)
      .build()
  }

  internal companion object {
    const val EXTRA_REQUEST = "remote_host_request"
    private const val CHANNEL_ID = "remote_snap_local_session"
    private const val NOTIFICATION_ID = 8473
    private val random = SecureRandom()
  }
}
