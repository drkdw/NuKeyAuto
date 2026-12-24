package com.ddw.nukeyauto.di

import com.ddw.nukeyauto.data.api.NukiApiService
import com.ddw.nukeyauto.data.model.ActionRequest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import java.io.IOException
import java.net.ConnectException
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Runs the app's real HTTP client against a local server: an open may reach Nuki once at most. */
class SendOnceTest {

    private val actions = AtomicInteger()

    /** Reads complete requests; [answer] false drops the connection instead of answering. */
    private fun withServer(answer: (request: Int) -> Boolean, response: String = "200 OK", block: (url: String) -> Unit) {
        ServerSocket(0).use { server ->
            thread(isDaemon = true) {
                try {
                    while (true) server.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        while (true) {
                            var length = 0
                            var line = input.readLine() ?: break
                            while (line.isNotEmpty()) {
                                if (line.startsWith("Content-Length:", true)) length = line.substringAfter(":").trim().toInt()
                                line = input.readLine() ?: break
                            }
                            repeat(length) { input.read() }
                            if (!answer(actions.incrementAndGet())) break
                            socket.getOutputStream().write("HTTP/1.1 $response\r\nContent-Length: 0\r\n\r\n".toByteArray())
                        }
                    }
                } catch (_: IOException) {
                    // server closed, test over
                }
            }
            block("http://127.0.0.1:${server.localPort}/")
        }
    }

    private fun NukiApiService.open(request: ActionRequest = ActionRequest(3)): IOException? = runBlocking {
        try {
            performAction(1L, request)
            null
        } catch (e: IOException) {
            e
        }
    }

    @Test
    fun `plain OkHttp resends on a dropped connection, so the guard is needed`() =
        withServer(answer = { it == 1 }) { url ->
            val client = OkHttpClient()
            fun post() = client.newCall(Request.Builder().url(url).post("{}".toRequestBody()).build()).execute().close()
            post()
            try { post() } catch (_: IOException) { }
            assertTrue(actions.get() > 2)
        }

    @Test
    fun `the app sends an action once when the connection drops, and says it may have arrived`() =
        withServer(answer = { it == 1 }) { url ->
            val api = AppModule.nukiApi(mock(), url)
            assertEquals(null, api.open())
            val error = api.open()
            assertEquals(2, actions.get())
            assertFalse("must not count as never sent", error is ConnectException)
        }

    @Test
    fun `a failure before anything was sent may be retried`() {
        // Accepts the connection but talks no TLS, like a captive portal
        withServer(answer = { false }) { url ->
            assertTrue(AppModule.nukiApi(mock(), url.replace("http:", "https:")).open() is ConnectException)
        }
        // Nobody listens
        val port = ServerSocket(0).use { it.localPort }
        assertTrue(AppModule.nukiApi(mock(), "http://127.0.0.1:$port/").open() is ConnectException)
        // Name does not resolve
        assertTrue(AppModule.nukiApi(mock(), "http://nuki.invalid/").open() is ConnectException)
    }

    @Test
    fun `an action cancelled while connecting never leaves the phone`() =
        withServer(answer = { true }) { url ->
            val error = AppModule.nukiApi(mock(), url).open(ActionRequest(3).apply { maySend = { false } })
            assertTrue(error is ConnectException)
            assertEquals(0, actions.get())
        }

    @Test
    fun `a redirect to a dead server does not count as never sent`() {
        val dead = ServerSocket(0).use { it.localPort }
        withServer(answer = { true }, response = "302 Found\r\nLocation: http://127.0.0.1:$dead/") { url ->
            val error = AppModule.nukiApi(mock(), url).open()
            assertEquals(1, actions.get())
            assertTrue(error != null && error !is ConnectException)
        }
    }
}
