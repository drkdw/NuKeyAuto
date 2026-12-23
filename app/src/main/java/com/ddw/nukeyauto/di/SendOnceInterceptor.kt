package com.ddw.nukeyauto.di

import com.ddw.nukeyauto.data.model.ActionRequest
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import retrofit2.Invocation
import java.io.IOException
import java.net.ConnectException

/** A request body that OkHttp may write only once, which rules out its silent resends. */
class OneShotBody(private val body: RequestBody, private val maySend: () -> Boolean) : RequestBody() {
    /** False as long as the server can not have received the request. */
    @Volatile var started = false
        private set

    override fun contentType() = body.contentType()
    override fun contentLength() = body.contentLength()
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) {
        if (!maySend()) throw IOException("cancelled or too late")
        started = true
        body.writeTo(sink)
    }
}

/**
 * Makes sending a lock action safe: at most once, and with a clear answer to whether it can have
 * arrived. Every failure before the body was sent (connect timeout, no route, TLS handshake)
 * becomes a [ConnectException], the only failure after which the action may be sent again.
 */
class SendOnceInterceptor(private val pool: ConnectionPool) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val action = original.tag(Invocation::class.java)?.arguments()?.firstNotNullOfOrNull { it as? ActionRequest }
        val body = OneShotBody(original.body ?: return chain.proceed(original), action?.maySend ?: { true })
        // An idle connection can be dead without anyone knowing after the phone left the car's
        // Wi-Fi, and an action written into it is lost. A fresh connection proves itself first.
        pool.evictAll()
        try {
            return chain.proceed(original.newBuilder().method(original.method, body).build())
        } catch (e: IOException) {
            // Wrapped: after a redirect even a ConnectException can come from a second request
            if (body.started) throw IOException(e)
            throw ConnectException("Never sent: $e").apply { initCause(e) }
        }
    }
}
