package com.cameraremote.preview

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.cameraremote.R
import com.cameraremote.pairing.PairingSession
import org.json.JSONObject

class PreviewCaptureService : Service() {
  private var sessionId: String? = null
  private var consent: Intent? = null
  private var sender: PreviewSender? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val id = intent?.getStringExtra(EXTRA_SESSION)
    if (id == null || !PairingSession.expectsPreview(id)) {
      stopSelf(startId)
      return START_NOT_STICKY
    }
    sessionId = id
    consent = consentIntent(intent)
    try {
      val notification = notification()
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
      } else {
        startForeground(NOTIFICATION_ID, notification)
      }
      checkNotNull(consent)
      PairingSession.attachPreview(id, this)
    } catch (e: RuntimeException) {
      Log.w("CameraRemote", "Preview service could not start", e)
      PairingSession.previewEnded(id, "unavailable")
      stopSelf(startId)
    }
    return START_NOT_STICKY
  }

  internal fun startVideo() {
    val permission = consent ?: return
    val id = sessionId ?: return
    consent = null
    try {
      val preview = PreviewSender(
        context = applicationContext,
        permission = permission,
        send = { PairingSession.sendPreviewSignal(id, it) },
        onEnded = { status ->
          PairingSession.previewEnded(id, status)
          stopSelf()
        },
      )
      sender = preview
      preview.start()
    } catch (e: RuntimeException) {
      Log.w("CameraRemote", "Preview capture could not start", e)
      PairingSession.previewEnded(id, "unavailable")
      stopSelf()
    }
  }

  internal fun receive(message: JSONObject) {
    sender?.receive(message)
  }

  internal fun stopVideo() {
    consent = null
    sender?.close()
    sender = null
    stopSelf()
  }

  override fun onDestroy() {
    sender?.close()
    sender = null
    sessionId?.let { PairingSession.previewEnded(it, "stopped") }
    super.onDestroy()
  }

  private fun notification(): Notification {
    val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager = getSystemService(NotificationManager::class.java)
      manager.createNotificationChannel(NotificationChannel(
        CHANNEL_ID, "Camera preview", NotificationManager.IMPORTANCE_LOW,
      ))
      Notification.Builder(this, CHANNEL_ID)
    } else {
      @Suppress("DEPRECATION")
      Notification.Builder(this)
    }
    return builder.setSmallIcon(android.R.drawable.ic_menu_camera)
      .setContentTitle(getString(R.string.app_name))
      .setContentText("Sharing the camera preview with your paired device")
      .setOngoing(true)
      .build()
  }

  @Suppress("DEPRECATION")
  private fun consentIntent(intent: Intent): Intent? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      intent.getParcelableExtra(EXTRA_CONSENT, Intent::class.java)
    } else {
      intent.getParcelableExtra(EXTRA_CONSENT)
    }

  internal companion object {
    private const val CHANNEL_ID = "camera_remote_preview"
    private const val NOTIFICATION_ID = 8471
    private const val EXTRA_SESSION = "preview_session"
    private const val EXTRA_CONSENT = "preview_consent"

    fun start(context: Context, id: String, consent: Intent) {
      val intent = Intent(context, PreviewCaptureService::class.java)
        .putExtra(EXTRA_SESSION, id)
        .putExtra(EXTRA_CONSENT, consent)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }
  }
}
