package com.ddw.nukeyauto.di

import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.IOException
import java.net.ConnectException

/** A request body that OkHttp may write only once, which rules out its silent resends. */
class OneShotBody(private val body: RequestBody) : RequestBody() {
    /** False as long as the server can not have received the request. */
    @Volatile var started = false
        private set

    override fun contentType() = body.contentType()
    override fun contentLength() = body.contentLength()
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) {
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
        val body = OneShotBody(original.body ?: return chain.proceed(original))
        // An idle connection can be dead without anyone knowing after the phone left the car's
        // Wi-Fi, and an action written into it is lost. A fresh connection proves itself first.
        pool.evictAll()
        try {
            return chain.proceed(original.newBuilder().method(original.method, body).build())
        } catch (e: IOException) {
            if (body.started) throw e
            throw ConnectException("Never sent: $e").apply { initCause(e) }
        }
    }
}
