package com.ddw.nukeyauto.di

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** An "open the door" request may reach the server once at most, also when the connection drops. */
class OneShotBodyTest {

    /** Answers the first request, then drops the connection after reading each next one. */
    private fun postsReceived(wrap: (RequestBody) -> RequestBody): Int {
        val received = AtomicInteger()
        ServerSocket(0).use { server ->
            thread(isDaemon = true) {
                try {
                    while (true) server.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        while (true) {
                            var line = input.readLine() ?: break
                            while (line.isNotEmpty()) line = input.readLine() ?: break
                            repeat(BODY.length) { input.read() }
                            if (received.incrementAndGet() > 1) break // drop without an answer
                            socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".toByteArray())
                        }
                    }
                } catch (_: IOException) {
                    // server closed, test over
                }
            }
            val client = OkHttpClient()
            val url = "http://127.0.0.1:${server.localPort}/"
            fun post() = client.newCall(Request.Builder().url(url).post(wrap(BODY.toRequestBody())).build())
                .execute().close()
            post()
            try { post() } catch (_: IOException) { }
        }
        return received.get() - 1
    }

    @Test
    fun `a dropped connection never sends the action twice`() {
        assertTrue("OkHttp resends by itself, so the wrapper is needed", postsReceived { it } > 1)
        assertEquals(1, postsReceived { OneShotBody(it) })
    }

    private companion object {
        const val BODY = "{}"
    }
}
