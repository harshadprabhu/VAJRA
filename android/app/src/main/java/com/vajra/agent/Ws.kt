package com.vajra.agent

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.net.URI
import java.security.SecureRandom
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * A small WebSocket client (RFC 6455) over TLS, so Vajra needs no extra library. One connection is
 * opened and kept open for the whole live session: no new handshake per request.
 */
class Ws(private val url: String, private val onMessage: (String) -> Unit, private val onClosed: (Int, String) -> Unit) {
    private var socket: SSLSocket? = null
    private var out: OutputStream? = null
    @Volatile var open = false
        private set
    private val rnd = SecureRandom()

    fun connect() {
        val u = URI(url)
        val s = SSLSocketFactory.getDefault().createSocket(u.host, if (u.port > 0) u.port else 443) as SSLSocket
        s.tcpNoDelay = true
        s.soTimeout = 0
        s.startHandshake()
        val keyBytes = ByteArray(16).also { rnd.nextBytes(it) }
        val key = android.util.Base64.encodeToString(keyBytes, android.util.Base64.NO_WRAP)
        val path = u.rawPath + (u.rawQuery?.let { "?$it" } ?: "")
        val o = s.outputStream
        o.write(("GET $path HTTP/1.1\r\nHost: ${u.host}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
            "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n").toByteArray())
        o.flush()
        val inp = DataInputStream(BufferedInputStream(s.inputStream, 65536))
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) { val b = inp.read(); if (b < 0) throw java.io.IOException("closed during handshake"); head.append(b.toChar()) }
        val status = head.lineSequence().first()
        if (!status.contains(" 101")) throw java.io.IOException("server said: ${status.take(80)}")
        socket = s; out = o; open = true
        Thread { readLoop(inp) }.apply { name = "ws-read"; isDaemon = true; start() }
    }

    private fun readLoop(inp: DataInputStream) {
        val msg = java.io.ByteArrayOutputStream()
        var code = 1006; var reason = "connection lost"
        try {
            while (open) {
                val b0 = inp.readUnsignedByte(); val b1 = inp.readUnsignedByte()
                val fin = b0 and 0x80 != 0
                val op = b0 and 0x0F
                var len = (b1 and 0x7F).toLong()
                if (len == 126L) len = inp.readUnsignedShort().toLong() else if (len == 127L) len = inp.readLong()
                val mask = if (b1 and 0x80 != 0) ByteArray(4).also { inp.readFully(it) } else null
                val data = ByteArray(len.toInt()); inp.readFully(data)
                if (mask != null) for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
                when (op) {
                    0, 1, 2 -> { msg.write(data); if (fin) { onMessage(String(msg.toByteArray(), Charsets.UTF_8)); msg.reset() } }
                    8 -> {
                        if (data.size >= 2) { code = ((data[0].toInt() and 255) shl 8) or (data[1].toInt() and 255); reason = String(data, 2, data.size - 2, Charsets.UTF_8) }
                        else { code = 1000; reason = "" }
                        break
                    }
                    9 -> send(10, data)
                }
            }
        } catch (_: Exception) {
        } finally {
            val was = open
            open = false
            runCatching { socket?.close() }
            if (was) onClosed(code, reason)
        }
    }

    fun send(text: String) = send(1, text.toByteArray(Charsets.UTF_8))

    @Synchronized
    private fun send(op: Int, payload: ByteArray) {
        val o = out ?: return
        if (!open && op != 8) return
        val head = java.io.ByteArrayOutputStream()
        head.write(0x80 or op)
        when {
            payload.size < 126 -> head.write(0x80 or payload.size)
            payload.size < 65536 -> { head.write(0x80 or 126); head.write(payload.size shr 8); head.write(payload.size and 255) }
            else -> { head.write(0x80 or 127); for (i in 7 downTo 0) head.write(((payload.size.toLong() shr (8 * i)) and 255).toInt()) }
        }
        val m = ByteArray(4).also { rnd.nextBytes(it) }
        head.write(m)
        val masked = ByteArray(payload.size) { (payload[it].toInt() xor m[it % 4].toInt()).toByte() }
        try { o.write(head.toByteArray()); o.write(masked); o.flush() } catch (_: Exception) { open = false; runCatching { socket?.close() } }
    }

    fun close() {
        if (!open) return
        send(8, byteArrayOf(0x03, 0xE8.toByte()))
        open = false
        runCatching { socket?.close() }
    }
}
