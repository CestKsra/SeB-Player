package com.ksra.sebplayer

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * WATCH PARTY transport (prototype) — OkHttp WebSocket.
 *
 * WHY a new dependency: Android has no built-in WebSocket client
 * (java.net.http is not on Android), and hand-rolling RFC 6455 +
 * TLS + ping/pong correctness is exactly the kind of code that
 * breaks on weak phones / flaky networks. OkHttp is the standard,
 * ~800KB. DECISION NEEDED (Instinct/Shehab): accept the dep, or
 * accept a hand-rolled client. Gradle line in PATCH-PLAN.md.
 *
 * wss:// only: the manifest already sets usesCleartextTraffic=false
 * + network_security_config, so ws:// would be blocked anyway.
 */
class WpOkHttpTransport : WpTransport {
    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS) // dead-peer detection
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // WS: no read timeout
        .build()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var closedByUs = false

    override fun connect(url: String, onFrame: (String) -> Unit,
                         onClosed: (String?) -> Unit) {
        closedByUs = false
        val request = Request.Builder().url(url).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                onFrame(text)
            }
            override fun onClosing(webSocket: WebSocket, code: Int,
                                   reason: String) {
                webSocket.close(1000, null)
                if (!closedByUs) onClosed(reason.ifBlank { null })
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable,
                                   response: Response?) {
                if (!closedByUs)
                    onClosed(t.message ?: "connection failed")
            }
        })
    }

    override fun send(frame: String): Boolean =
        socket?.send(frame) ?: false

    override fun close() {
        closedByUs = true
        socket?.close(1000, "leave")
        socket = null
    }
}
