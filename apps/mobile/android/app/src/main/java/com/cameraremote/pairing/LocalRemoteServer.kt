package com.cameraremote.pairing

import io.netty.bootstrap.ServerBootstrap
import io.netty.buffer.Unpooled
import io.netty.channel.Channel
import io.netty.channel.ChannelFutureListener
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInitializer
import io.netty.channel.ChannelOption
import io.netty.channel.SimpleChannelInboundHandler
import io.netty.channel.group.DefaultChannelGroup
import io.netty.channel.nio.NioEventLoopGroup
import io.netty.channel.socket.SocketChannel
import io.netty.channel.socket.nio.NioServerSocketChannel
import io.netty.handler.codec.http.DefaultFullHttpResponse
import io.netty.handler.codec.http.FullHttpRequest
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpHeaderValues
import io.netty.handler.codec.http.HttpMethod
import io.netty.handler.codec.http.HttpObjectAggregator
import io.netty.handler.codec.http.HttpResponseStatus
import io.netty.handler.codec.http.HttpServerCodec
import io.netty.handler.codec.http.HttpVersion
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame
import io.netty.handler.codec.http.websocketx.PingWebSocketFrame
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame
import io.netty.handler.codec.http.websocketx.WebSocketFrame
import io.netty.handler.codec.http.websocketx.WebSocketFrameAggregator
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler
import io.netty.handler.timeout.IdleState
import io.netty.handler.timeout.IdleStateEvent
import io.netty.handler.timeout.IdleStateHandler
import org.json.JSONException
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit

internal class RemoteBrowser(private val channel: Channel) {
  val connected: Boolean
    get() = channel.isActive

  fun send(message: JSONObject) {
    if (channel.isActive && channel.isWritable) {
      channel.writeAndFlush(TextWebSocketFrame(message.toString()))
        .addListener(ChannelFutureListener.CLOSE_ON_FAILURE)
    } else {
      channel.close()
    }
  }

  fun close() {
    channel.writeAndFlush(CloseWebSocketFrame(1000, "Session ended"))
      .addListener(ChannelFutureListener.CLOSE)
  }
}

internal class LocalRemoteServer(
  private val assets: Map<String, WebAsset>,
  private val onMessage: (RemoteBrowser, JSONObject) -> Unit,
  private val onDisconnect: (RemoteBrowser) -> Unit,
) : AutoCloseable {
  private val events = NioEventLoopGroup(1)
  private val connections = DefaultChannelGroup(events.next(), true)

  fun bind(address: Inet4Address): String {
    val listener = ServerBootstrap().group(events)
      .channel(NioServerSocketChannel::class.java)
      .option(ChannelOption.SO_BACKLOG, MAX_CONNECTIONS)
      .childOption(ChannelOption.TCP_NODELAY, true)
      .childHandler(object : ChannelInitializer<SocketChannel>() {
        override fun initChannel(channel: SocketChannel) {
          if (!connections.add(channel) || connections.size > MAX_CONNECTIONS) {
            channel.close()
            return
          }
          channel.pipeline().addLast(
            IdleStateHandler(12, 5, 0),
            HttpServerCodec(1024, 8192, 8192),
            HttpObjectAggregator(1024),
            WebRoutes(),
            WebSocketServerProtocolHandler("/socket", null, false, MAX_MESSAGE),
            WebSocketFrameAggregator(MAX_MESSAGE),
            BrowserMessages(channel),
          )
        }
      })
      .bind(InetSocketAddress(address, 0)).syncUninterruptibly().channel()
    connections.add(listener)
    return "http://${address.hostAddress}:${(listener.localAddress() as InetSocketAddress).port}"
  }

  override fun close() {
    connections.close()
    events.shutdownGracefully(0, 2, TimeUnit.SECONDS)
  }

  private inner class WebRoutes : SimpleChannelInboundHandler<FullHttpRequest>() {
    override fun channelRead0(ctx: ChannelHandlerContext, request: FullHttpRequest) {
      val local = ctx.channel().localAddress() as InetSocketAddress
      val host = "${local.address.hostAddress}:${local.port}"
      val origin = "http://$host"
      val path = request.uri()
      when {
        !request.decoderResult().isSuccess || request.method() != HttpMethod.GET ->
          respond(ctx, HttpResponseStatus.BAD_REQUEST)
        request.headers().getAll(HttpHeaderNames.HOST) != listOf(host) ->
          respond(ctx, HttpResponseStatus.FORBIDDEN)
        path == "/socket" -> {
          if (request.headers().getAll(HttpHeaderNames.ORIGIN) == listOf(origin) &&
            request.headers().containsValue(HttpHeaderNames.UPGRADE, HttpHeaderValues.WEBSOCKET, true)
          ) {
            ctx.fireChannelRead(request.retain())
          } else {
            respond(ctx, HttpResponseStatus.FORBIDDEN)
          }
        }
        path == "/health" -> respond(ctx, HttpResponseStatus.OK, HEALTH, origin)
        else -> {
          val asset = assets[path]
          if (asset == null) respond(ctx, HttpResponseStatus.NOT_FOUND)
          else respond(ctx, HttpResponseStatus.OK, asset, origin)
        }
      }
    }

    private fun respond(
      ctx: ChannelHandlerContext,
      status: HttpResponseStatus,
      asset: WebAsset? = null,
      origin: String = "",
    ) {
      val content = asset?.let { Unpooled.wrappedBuffer(it.bytes) } ?: Unpooled.EMPTY_BUFFER
      val response = DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, content)
      response.headers().setInt(HttpHeaderNames.CONTENT_LENGTH, content.readableBytes())
        .set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE)
        .set(HttpHeaderNames.CACHE_CONTROL, "no-store")
        .set("X-Content-Type-Options", "nosniff")
        .set("Referrer-Policy", "no-referrer")
      if (asset != null) response.headers().set(HttpHeaderNames.CONTENT_TYPE, asset.contentType)
      if (origin.isNotEmpty()) {
        response.headers().set("Content-Security-Policy",
          "default-src 'self'; img-src 'self' data:; connect-src 'self' ws://${origin.removePrefix("http://")}; frame-ancestors 'none'")
      }
      ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE)
    }
  }

  private inner class BrowserMessages(channel: Channel) : SimpleChannelInboundHandler<WebSocketFrame>() {
    private val browser = RemoteBrowser(channel)
    private var upgraded = false
    private var windowStarted = System.nanoTime()
    private var messages = 0

    override fun channelRead0(ctx: ChannelHandlerContext, frame: WebSocketFrame) {
      if (frame !is TextWebSocketFrame) {
        browser.close()
        return
      }
      val now = System.nanoTime()
      if (now - windowStarted >= TimeUnit.SECONDS.toNanos(1)) {
        windowStarted = now
        messages = 0
      }
      if (++messages > 96) {
        browser.close()
        return
      }
      try {
        onMessage(browser, JSONObject(frame.text()))
      } catch (_: JSONException) {
        browser.close()
      }
    }

    override fun userEventTriggered(ctx: ChannelHandlerContext, event: Any) {
      when {
        event is WebSocketServerProtocolHandler.HandshakeComplete -> upgraded = true
        event is IdleStateEvent && event.state() == IdleState.READER_IDLE -> ctx.close()
        event is IdleStateEvent && event.state() == IdleState.WRITER_IDLE && upgraded ->
          ctx.writeAndFlush(PingWebSocketFrame()).addListener(ChannelFutureListener.CLOSE_ON_FAILURE)
      }
      ctx.fireUserEventTriggered(event)
    }

    override fun channelInactive(ctx: ChannelHandlerContext) {
      if (upgraded) onDisconnect(browser)
      ctx.fireChannelInactive()
    }

    override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) {
      ctx.close()
    }
  }

  private companion object {
    const val MAX_CONNECTIONS = 16
    const val MAX_MESSAGE = 64 * 1024
    val HEALTH = WebAsset("""{"ok":true,"service":"camera-remote"}""".toByteArray(), "application/json")
  }
}
