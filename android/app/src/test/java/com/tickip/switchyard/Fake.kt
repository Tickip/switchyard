package com.tickip.switchyard

import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread

/** A small web server on this computer that answers with whatever text a test gives it. */
class Fake(val answer: (path: String, headers: Map<String, String>) -> String) {
    val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val url = "http://127.0.0.1:${socket.localPort}/"
    val requests: MutableList<Pair<String, Map<String, String>>> = Collections.synchronizedList(mutableListOf())

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: Exception) { break }
                if (socket.isClosed) { // One more can get in while it closes.
                    client.close()
                    break
                }
                thread(isDaemon = true) {
                    try {
                        client.use {
                            val lines = generateSequence(it.getInputStream().bufferedReader()::readLine).takeWhile { l -> l.isNotEmpty() }.toList()
                            val path = lines.first().split(' ')[1]
                            val headers = lines.drop(1).associate { l -> l.substringBefore(':').lowercase() to l.substringAfter(':').trim() }
                            requests += path to headers
                            it.getOutputStream().apply { write(answer(path, headers).toByteArray()); flush() }
                        }
                    } catch (_: Exception) {
                        // The app hung up.
                    }
                }
            }
        }
    }
}

fun httpOk(body: String) =
    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"

fun httpCode(n: Int, vararg headers: String) =
    "HTTP/1.1 $n X\r\n${headers.joinToString("") { "$it\r\n" }}Content-Length: 0\r\nConnection: close\r\n\r\n"
