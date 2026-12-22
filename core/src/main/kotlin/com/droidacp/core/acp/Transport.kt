package com.droidacp.core.acp

/** What a [Transport] tells its owner. Calls may arrive on any thread. */
interface TransportListener {
    fun onOpen()
    fun onMessage(text: String)

    /** Called exactly once, whether we closed, the other side closed, or something failed. */
    fun onClosed(reason: String, error: Throwable?)
}

/**
 * The `error` of [TransportListener.onClosed] when trying again can't help: the other end
 * refused us (HTTP 4xx, such as a rejected token), or the address isn't valid.
 */
class ConnectionRefusedException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The `error` of [TransportListener.onClosed] when the other end answered HTTP 503: busy for a
 * moment, so trying again soon may work. PlasmaLLM answers so when Tailscale couldn't check
 * the device in time (companion protocol 36).
 */
class ServiceUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * A two-way pipe that carries JSON-RPC messages, one whole message per call.
 *
 * ACP doesn't care how the messages travel. DroidACP has two transports:
 *
 * - [WebSocketTransport]: to `acp-bridge.js` on another machine (or in Termux).
 * - `LocalTransport` (in the `agent` package): to the agent built into this app.
 *   No network involved — the messages are passed along in memory.
 */
interface Transport {
    /** Start connecting. The listener hears `onOpen` when messages can flow. */
    fun connect()

    /** Queue a message. Returns false if the transport is closed. */
    fun send(text: String): Boolean

    /** Bytes queued and not yet sent, where the transport can tell (a WebSocket); else 0. */
    val queuedBytes: Long get() = 0L

    fun close()
}
