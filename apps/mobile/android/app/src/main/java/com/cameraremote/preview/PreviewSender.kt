package com.cameraremote.preview

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import kotlin.math.max
import kotlin.math.min

internal class PreviewSender(
  private val context: Context,
  private val permission: Intent,
  private val send: (JSONObject) -> Unit,
  private val onEnded: (String) -> Unit,
) {
  private val main = Handler(Looper.getMainLooper())
  private var closed = false
  private var remoteDescriptionSet = false
  private var answerReceived = false
  private var localDescriptionSent = false
  private var captureStarted = false
  private val remoteCandidates = mutableListOf<IceCandidate>()
  private val localCandidates = mutableListOf<IceCandidate>()
  private var egl: EglBase? = null
  private var factory: PeerConnectionFactory? = null
  private var peer: PeerConnection? = null
  private var source: VideoSource? = null
  private var track: VideoTrack? = null
  private var textures: SurfaceTextureHelper? = null
  private var capturer: ScreenCapturerAndroid? = null

  fun start() {
    if (!initialized) {
      PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context)
        .createInitializationOptions())
      initialized = true
    }
    val graphics = EglBase.create().also { egl = it }
    // The Android monitor follows ConnectivityManager networks. The downstream
    // interface of a phone hosting a hotspot may only appear in the OS interface list.
    val options = PeerConnectionFactory.Options().apply { disableNetworkMonitor = true }
    val connectionFactory = PeerConnectionFactory.builder()
      .setOptions(options)
      .setVideoEncoderFactory(DefaultVideoEncoderFactory(graphics.eglBaseContext, true, false))
      .setVideoDecoderFactory(DefaultVideoDecoderFactory(graphics.eglBaseContext))
      .createPeerConnectionFactory().also { factory = it }
    val config = PeerConnection.RTCConfiguration(emptyList()).apply {
      sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
    }
    val connection = checkNotNull(connectionFactory.createPeerConnection(config, observer())).also { peer = it }
    val videoSource = connectionFactory.createVideoSource(true).also { source = it }
    val videoTrack = connectionFactory.createVideoTrack("camera-preview", videoSource).also { track = it }
    checkNotNull(connection.addTransceiver(videoTrack, RtpTransceiver.RtpTransceiverInit(
      RtpTransceiver.RtpTransceiverDirection.SEND_ONLY,
    )))
    val textureHelper = checkNotNull(SurfaceTextureHelper.create("CameraPreview", graphics.eglBaseContext))
      .also { textures = it }
    val screen = ScreenCapturerAndroid(permission, object : MediaProjection.Callback() {
      override fun onStop() = post { onEnded("stopped") }
      override fun onCapturedContentResize(width: Int, height: Int) = post {
        if (captureStarted && width > 0 && height > 0) {
          val (w, h) = previewSize(width, height)
          capturer?.changeCaptureFormat(w, h, FPS)
        }
      }
    }).also { capturer = it }
    screen.initialize(textureHelper, context, videoSource.capturerObserver)
    val display = context.resources.displayMetrics
    val (width, height) = previewSize(display.widthPixels, display.heightPixels)
    captureStarted = true
    screen.startCapture(width, height, FPS)
    connection.createOffer(descriptionObserver(onCreate = { offer ->
      connection.setLocalDescription(descriptionObserver(onSet = {
        send(JSONObject().put("type", "offer").put("sdp", offer.description))
        localDescriptionSent = true
        localCandidates.forEach(::sendCandidate)
        localCandidates.clear()
      }), offer)
    }), MediaConstraints())
  }

  fun receive(message: JSONObject) {
    val connection = peer ?: return
    when (message.optString("type")) {
      "answer" -> {
        if (answerReceived || !localDescriptionSent) return
        answerReceived = true
        val answer = SessionDescription(SessionDescription.Type.ANSWER, message.getString("sdp"))
        connection.setRemoteDescription(descriptionObserver(onSet = {
          remoteDescriptionSet = true
          remoteCandidates.forEach { connection.addIceCandidate(it) }
          remoteCandidates.clear()
        }), answer)
      }
      "ice" -> {
        val candidate = IceCandidate(message.optString("mid"), message.optInt("index"),
          message.getString("candidate"))
        if (remoteDescriptionSet) connection.addIceCandidate(candidate)
        else if (remoteCandidates.size < 64) remoteCandidates.add(candidate)
      }
    }
  }

  fun close() {
    if (closed) return
    closed = true
    if (captureStarted) {
      try { capturer?.stopCapture() } catch (e: RuntimeException) {
        Log.w("CameraRemote", "Could not stop the preview capturer", e)
      }
    }
    capturer?.dispose()
    peer?.dispose()
    track?.dispose()
    source?.dispose()
    textures?.dispose()
    factory?.dispose()
    egl?.release()
  }

  private fun sendCandidate(ice: IceCandidate) {
    send(JSONObject().put("type", "ice").put("mid", ice.sdpMid ?: "")
      .put("index", ice.sdpMLineIndex).put("candidate", ice.sdp))
  }

  private fun observer() = object : PeerConnection.Observer {
    override fun onIceCandidate(candidate: IceCandidate) = post {
      if (localDescriptionSent) sendCandidate(candidate)
      else if (localCandidates.size < 64) localCandidates.add(candidate)
    }
    override fun onConnectionChange(state: PeerConnection.PeerConnectionState) = post {
      Log.i("CameraRemote", "previewPeerState=${state.name}")
      if (state == PeerConnection.PeerConnectionState.FAILED) onEnded("unavailable")
    }
    override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
    override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
    override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
    override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
    override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit
    override fun onAddStream(stream: MediaStream) = Unit
    override fun onRemoveStream(stream: MediaStream) = Unit
    override fun onDataChannel(channel: DataChannel) = Unit
    override fun onRenegotiationNeeded() = Unit
  }

  private fun descriptionObserver(
    onCreate: (SessionDescription) -> Unit = {},
    onSet: () -> Unit = {},
  ) = object : SdpObserver {
    override fun onCreateSuccess(description: SessionDescription) = post { onCreate(description) }
    override fun onSetSuccess() = post(onSet)
    override fun onCreateFailure(error: String) = negotiationFailed(error)
    override fun onSetFailure(error: String) = negotiationFailed(error)
  }

  private fun negotiationFailed(error: String) = post {
    Log.w("CameraRemote", "Preview negotiation failed: $error")
    onEnded("unavailable")
  }

  private fun post(action: () -> Unit) {
    main.post { if (!closed) action() }
  }

  private fun previewSize(width: Int, height: Int): Pair<Int, Int> {
    val scale = min(1.0, 1280.0 / max(width, height))
    return max(2, (width * scale).toInt() / 2 * 2) to max(2, (height * scale).toInt() / 2 * 2)
  }

  private companion object {
    const val FPS = 24
    var initialized = false
  }
}
