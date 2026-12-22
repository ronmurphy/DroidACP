package com.droidacp.core

import com.droidacp.core.acp.ConnectionRefusedException
import com.droidacp.core.acp.ServiceUnavailableException
import com.droidacp.core.acp.TransportListener
import com.droidacp.core.acp.WebSocketTransport
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The transport's own thread for the listener: a slow one (the tablet, replaying a long chat)
 * mustn't stop OkHttp reading the other end's pongs, and still hears everything in order.
 */
class WebSocketTransportTest {
    private val server = MockWebServer()

    @AfterTest
    fun cleanUp() = server.shutdown()

    /** A listener that takes [perMessageMs] with each message, as a slow device does. */
    private class Slow(private val perMessageMs: Long) : TransportListener {
        val heard = CopyOnWriteArrayList<String>()
        val closed = CompletableFuture<String>()
        val closedAfter = CompletableFuture<Int>()

        override fun onOpen() {}

        override fun onMessage(text: String) {
            Thread.sleep(perMessageMs)
            heard += text
        }

        override fun onClosed(reason: String, error: Throwable?) {
            closedAfter.complete(heard.size)
            closed.complete(reason)
        }
    }

    private fun serve(onOpen: (WebSocket) -> Unit): String {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = onOpen(webSocket)

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
        }))
        server.start()
        return server.url("/").toString().replaceFirst("http", "ws")
    }

    private fun waitUntil(timeoutMs: Long, check: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!check() && System.currentTimeMillis() < end) Thread.sleep(20)
    }

    @Test
    fun aSlowListenerDoesntMissThePongs() {
        val url = serve { ws -> repeat(4) { ws.send("""{"n":$it}""") } }
        // Pings every 200 ms; each message takes 500 ms to handle: 2 s, ten pings. On OkHttp's
        // reading thread, the first pong went unread and OkHttp ended the connection.
        val client = OkHttpClient.Builder().pingInterval(200, TimeUnit.MILLISECONDS).build()
        val listener = Slow(perMessageMs = 500)
        val transport = WebSocketTransport(client, url, null, listener)
        transport.connect()

        waitUntil(5_000) { listener.heard.size == 4 || listener.closed.isDone }
        assertFalse(listener.closed.isDone, "closed: ${listener.closed.getNow(null)}")
        assertEquals((0..3).map { """{"n":$it}""" }, listener.heard)

        transport.close()
        assertEquals("Disconnected", listener.closed.get(2, TimeUnit.SECONDS))
    }

    @Test
    fun theEndIsHeardAfterEveryMessageBeforeIt() {
        val url = serve { ws ->
            repeat(3) { ws.send("""{"n":$it}""") }
            ws.close(1000, "bye")
        }
        val listener = Slow(perMessageMs = 150)
        WebSocketTransport(OkHttpClient(), url, null, listener).connect()

        assertEquals("bye", listener.closed.get(5, TimeUnit.SECONDS))
        assertEquals(3, listener.closedAfter.get(), "every message came before the end")
        assertTrue(listener.heard.size == 3)
    }

    /** How the connection ended: the reason and the error. */
    private class Ending : TransportListener {
        val ended = CompletableFuture<Pair<String, Throwable?>>()
        override fun onOpen() {}
        override fun onMessage(text: String) {}
        override fun onClosed(reason: String, error: Throwable?) {
            ended.complete(reason to error)
        }
    }

    /** The other end answers the upgrade with [response] instead. */
    private fun answer(response: MockResponse): Pair<String, Throwable?> {
        server.enqueue(response)
        server.start()
        val listener = Ending()
        WebSocketTransport(OkHttpClient(), server.url("/").toString().replaceFirst("http", "ws"), "t", listener).connect()
        return listener.ended.get(5, TimeUnit.SECONDS)
    }

    private fun json(code: Int, body: String) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun aBusyAnswerSaysPlasmaLlmsOwnWordsAndCanBeTriedAgain() {
        val words = "Plasma LLM couldn't check this device with Tailscale just now. Try again."
        val (reason, error) = answer(json(503, """{"error":"$words"}"""))
        assertEquals(words, reason)
        assertIs<ServiceUnavailableException>(error)
        assertFalse(error is ConnectionRefusedException)
    }

    @Test
    fun aRefusalSaysPlasmaLlmsOwnWordsAndIsForGood() {
        val words = "Plasma LLM only lets in devices signed in to the same Tailscale account."
        val (reason, error) = answer(json(403, """{"error":"$words"}"""))
        assertEquals(words, reason)
        assertIs<ConnectionRefusedException>(error)
    }

    @Test
    fun aBusyAnswerWithoutABodyKeepsTheHttpWords() {
        val (reason, error) = answer(MockResponse().setResponseCode(503))
        assertTrue(reason.startsWith("HTTP 503"), reason)
        assertIs<ServiceUnavailableException>(error)
    }

    @Test
    fun aRefusalWithoutJsonKeepsTheUsualWords() {
        val (reason, error) = answer(MockResponse().setResponseCode(403).setBody("<html>Forbidden</html>"))
        assertEquals("The bridge rejected the token (HTTP 403)", reason)
        assertIs<ConnectionRefusedException>(error)
    }

    @Test
    fun longWordsAreCutShort() {
        val (reason, _) = answer(json(503, """{"error":"${"a".repeat(500)}"}"""))
        assertEquals(200, reason.length)
        assertTrue(reason.endsWith("…"))
    }
}
