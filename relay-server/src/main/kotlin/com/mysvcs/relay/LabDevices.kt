package com.mysvcs.relay

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Synthetic lab device fixtures for broker tests (Phase 7C.1):
 *  - TCP echo: accepts and echoes bytes (RouterOS binary-API shaped relay traffic).
 *  - TCP banner: sends "banner\n" on connect, then holds (fake SSH banner timing).
 *  - HTTP GET: records request line/headers, returns canned JSON identity body.
 *  - UDP echo: replies with the same datagram (SNMP-shaped polling through relay).
 *  - TCP probe sink: accepts then immediately closes (EOF semantics).
 */
object LabDevices {

    class TcpEcho(val requestedPort: Int = 0) {
        var actualPort: Int = 0; private set
        private var ss: ServerSocket? = null
        val connections = AtomicInteger(0)
        fun start(): TcpEcho {
            val s = ServerSocket(); s.reuseAddress = true
            s.bind(InetSocketAddress("127.0.0.1", requestedPort))
            actualPort = s.localPort
            ss = s
            Thread {
                while (true) {
                    val c = try { s.accept() } catch (_: Exception) { break }
                    connections.incrementAndGet()
                    Thread {
                        try {
                            val b = ByteArray(65536)
                            while (true) {
                                val n = c.getInputStream().read(b)
                                if (n <= 0) break
                                c.getOutputStream().apply { write(b, 0, n); flush() }
                            }
                        } catch (_: Exception) { } finally { try { c.close() } catch (_: Exception) { } }
                    }.apply { isDaemon = true }.start()
                }
            }.apply { isDaemon = true }.start()
            return this
        }
        fun close() { try { ss?.close() } catch (_: Exception) { } }
    }

    class TcpBanner(val requestedPort: Int = 0) {
        var actualPort: Int = 0; private set
        private var ss: ServerSocket? = null
        val connections = AtomicInteger(0)
        fun start(): TcpBanner {
            val s = ServerSocket(); s.reuseAddress = true
            s.bind(InetSocketAddress("127.0.0.1", requestedPort))
            actualPort = s.localPort
            ss = s
            Thread {
                while (true) {
                    val c: Socket = try { s.accept() } catch (_: Exception) { break }
                    connections.incrementAndGet()
                    Thread {
                        try {
                            c.getOutputStream().apply { write("banner\n".toByteArray()); flush() }
                            val b = ByteArray(4096)
                            while (true) { if (c.getInputStream().read(b) < 0) break }
                        } catch (_: Exception) { } finally { try { c.close() } catch (_: Exception) { } }
                    }.apply { isDaemon = true }.start()
                }
            }.apply { isDaemon = true }.start()
            return this
        }
        fun close() { try { ss?.close() } catch (_: Exception) { } }
    }

    class HttpGet(val requestedPort: Int = 0, val status: Int = 200, val body: String = "{\"identity\":\"LabRouter\"}") {
        var actualPort: Int = 0; private set
        private var ss: ServerSocket? = null
        val connections = AtomicInteger(0)
        val requestLines = ConcurrentLinkedQueue<String>()
        val headerLines = ConcurrentLinkedQueue<String>()
        @Volatile var lastRequestLine: String? = null
        fun start(): HttpGet {
            val s = ServerSocket(); s.reuseAddress = true
            s.bind(InetSocketAddress("127.0.0.1", requestedPort))
            actualPort = s.localPort
            ss = s
            Thread {
                while (true) {
                    val c: Socket = try { s.accept() } catch (_: Exception) { break }
                    connections.incrementAndGet()
                    Thread {
                        try {
                            val r = BufferedReader(InputStreamReader(c.getInputStream()))
                            val first = r.readLine() ?: ""
                            lastRequestLine = first
                            requestLines.add(first)
                            var line: String?
                            while (r.readLine().also { line = it } != null && line!!.isNotEmpty()) {
                                headerLines.add(line!!)
                            }
                            val bodyBytes = body.toByteArray()
                            val reason = if (status == 200) "OK" else "Unauthorized"
                            val head = "HTTP/1.1 $status $reason\r\nContent-Type: application/json\r\nContent-Length: ${bodyBytes.size}\r\nConnection: close\r\n\r\n"
                            c.getOutputStream().apply { write(head.toByteArray()); write(bodyBytes); flush() }
                        } catch (_: Exception) { } finally { try { c.close() } catch (_: Exception) { } }
                    }.apply { isDaemon = true }.start()
                }
            }.apply { isDaemon = true }.start()
            return this
        }
        fun close() { try { ss?.close() } catch (_: Exception) { } }
    }

    class UdpEcho(val requestedPort: Int = 0) {
        var actualPort: Int = 0; private set
        private var ds: DatagramSocket? = null
        val datagrams = AtomicInteger(0)
        fun start(): UdpEcho {
            val s = DatagramSocket(null) // unbound: no-arg constructor would pre-bind an ephemeral port
            s.bind(InetSocketAddress("127.0.0.1", requestedPort))
            actualPort = s.localPort
            ds = s
            Thread {
                while (true) {
                    try {
                        val buf = ByteArray(65535)
                        val pkt = DatagramPacket(buf, buf.size)
                        s.receive(pkt)
                        datagrams.incrementAndGet()
                        val reply = DatagramPacket(pkt.data, pkt.length, pkt.address, pkt.port)
                        s.send(reply)
                    } catch (_: Exception) { break }
                }
            }.apply { isDaemon = true }.start()
            return this
        }
        fun close() { try { ds?.close() } catch (_: Exception) { } }
    }

    /** Accepts a connection and immediately closes it (peer-EOF semantics). */
    class TcpProbeSink(val requestedPort: Int = 0) {
        var actualPort: Int = 0; private set
        private var ss: ServerSocket? = null
        val closedSeen = AtomicBoolean(false)
        fun start(): TcpProbeSink {
            val s = ServerSocket(); s.reuseAddress = true
            s.bind(InetSocketAddress("127.0.0.1", requestedPort))
            actualPort = s.localPort
            ss = s
            Thread {
                while (true) {
                    val c: Socket = try { s.accept() } catch (_: Exception) { break }
                    try { c.close() } catch (_: Exception) { }
                    closedSeen.set(true)
                }
            }.apply { isDaemon = true }.start()
            return this
        }
        fun close() { try { ss?.close() } catch (_: Exception) { } }
    }
}
