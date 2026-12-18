package org.fscreen.fcast

/** Callbacks shared by the FCast v3 (JSON) and v4 (FlatBuffers) control clients. */
interface FcastListener {
    fun onReady(version: Int)
    fun onClosed(reason: String?)
    fun onRemoteStop()
    fun onRemotePause()
    fun onRemoteResume()
}

/**
 * Control connection to a receiver. Both transports hand the receiver a URL to
 * our live MPEG-TS stream; they differ only in the wire protocol.
 */
interface FcastClient {
    fun connect(timeoutMs: Int = 4000): Boolean
    fun play(container: String, url: String, title: String? = null): Boolean
    fun close()
}
