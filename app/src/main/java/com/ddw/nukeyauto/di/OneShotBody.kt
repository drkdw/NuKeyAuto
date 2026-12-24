package com.ddw.nukeyauto.di

import okhttp3.RequestBody
import okio.BufferedSink

/** A request body that OkHttp may write only once, which rules out its silent resends. */
class OneShotBody(private val body: RequestBody) : RequestBody() {
    override fun contentType() = body.contentType()
    override fun contentLength() = body.contentLength()
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
}
