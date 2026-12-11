package com.example.engine

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

object NativeHttpClient {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15L, TimeUnit.SECONDS)
            .readTimeout(25L, TimeUnit.SECONDS)
            .writeTimeout(15L, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    data class FetchResponse(
        val status: Int,
        val statusText: String,
        val headers: Map<String, String>,
        val bodyText: String,
        val bodyBytes: ByteArray = ByteArray(0),
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is FetchResponse) return false
            return status == other.status &&
                statusText == other.statusText &&
                headers == other.headers &&
                bodyText == other.bodyText &&
                bodyBytes.contentEquals(other.bodyBytes)
        }

        override fun hashCode(): Int {
            var result = status
            result = 31 * result + statusText.hashCode()
            result = 31 * result + headers.hashCode()
            result = 31 * result + bodyText.hashCode()
            result = 31 * result + bodyBytes.contentHashCode()
            return result
        }
    }

    fun execute(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String,
        bodyIsBase64: Boolean = false,
    ): FetchResponse {
        val builder = Request.Builder().url(url)
        for ((k, v) in headers) {
            if (
                k.isNotBlank() &&
                !k.equals("Accept-Encoding", ignoreCase = true) &&
                !k.equals("Host", ignoreCase = true) &&
                !k.equals("Content-Length", ignoreCase = true)
            ) {
                builder.header(k, v)
            }
        }
        val upper = method.uppercase(Locale.ROOT)
        if (upper == "GET" || upper == "HEAD") {
            builder.method(upper, null)
        } else {
            val contentTypeHeader = headers["Content-Type"]
                ?: headers["content-type"]
                ?: if (bodyIsBase64) "application/octet-stream" else "application/json"
            val contentType = contentTypeHeader.toMediaTypeOrNull()
            val reqBody: RequestBody = if (bodyIsBase64) {
                val decoded = Base64.decode(body, Base64.DEFAULT)
                decoded.toRequestBody(contentType)
            } else {
                body.toRequestBody(contentType)
            }
            builder.method(upper, reqBody)
        }

        client.newCall(builder.build()).execute().use { response ->
            val responseHeaders = LinkedHashMap<String, String>()
            for (name in response.headers.names()) {
                responseHeaders[name.lowercase(Locale.ROOT)] = response.header(name).orEmpty()
            }
            val bytes = response.body?.byteStream()?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16384)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    val toWrite = minOf(read, 16_777_216 - total)
                    if (toWrite > 0) {
                        out.write(buf, 0, toWrite)
                        total += toWrite
                    }
                    if (total >= 16_777_216) break
                }
                out.toByteArray()
            } ?: ByteArray(0)

            val contentTypeLower = response.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
            val isBinary = contentTypeLower.contains("image/") ||
                contentTypeLower.contains("audio/") ||
                contentTypeLower.contains("video/") ||
                contentTypeLower.contains("wasm") ||
                contentTypeLower.contains("octet-stream")
            val bodyText = if (isBinary) "" else String(bytes, Charsets.UTF_8)

            return FetchResponse(
                status = response.code,
                statusText = response.message,
                headers = responseHeaders,
                bodyText = bodyText,
                bodyBytes = bytes,
            )
        }
    }
}
