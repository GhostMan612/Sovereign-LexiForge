// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai.download

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import java.io.IOException

/** Range-aware canned HTTP server: 200 for a full request, 206 for a
 * resume, 416 past the end. No sockets — an OkHttp interceptor.
 * [return416First] answers 416 to the first N ranged requests (a server
 * that rejects a mid-file Range) — the plain 416 path only fires past the
 * end of the content. */
class FakeRangeServer(
    private val content: ByteArray,
    var etag: String? = "\"v1\"",
    var failFirst: Int = 0,
    var failCode: Int = 429,
    var dropFirst: Int = 0,
    var return416First: Int = 0,
    var contentRangeOverride: String? = null,
    var truncateTo: Long = Long.MAX_VALUE,
    var contentType: String = "application/octet-stream",
) : Interceptor {
    var requests = 0
    val seenRanges = mutableListOf<String?>()
    val seenIfRange = mutableListOf<String?>()

    override fun intercept(chain: Interceptor.Chain): Response {
        requests++
        val request = chain.request()
        seenRanges += request.header("Range")
        seenIfRange += request.header("If-Range")
        if (dropFirst > 0) {
            dropFirst--
            throw IOException("simulated connection drop")
        }
        if (failFirst > 0) {
            failFirst--
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(failCode).message("fail")
                .body(ByteArray(0).toResponseBody(contentType.toMediaType()))
                .build()
        }
        val range = request.header("Range")
            ?.removePrefix("bytes=")?.removeSuffix("-")?.toLongOrNull() ?: 0L
        if (return416First > 0 && request.header("Range") != null) {
            return416First--
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(416).message("Range Not Satisfiable")
                .header("Content-Range", "bytes */${content.size}")
                .body(ByteArray(0).toResponseBody(contentType.toMediaType()))
                .build()
        }
        if (range >= content.size) {
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(416).message("Range Not Satisfiable")
                .header("Content-Range", "bytes */${content.size}")
                .body(ByteArray(0).toResponseBody(contentType.toMediaType()))
                .build()
        }
        val slice = content.copyOfRange(range.toInt(), content.size)
        val delivered = if (slice.size.toLong() > truncateTo) slice.copyOf(truncateTo.toInt()) else slice
        // The declared length stays the full slice even when the body is
        // truncated — that is what a dropped connection looks like.
        val body = object : ResponseBody() {
            override fun contentLength(): Long = slice.size.toLong()
            override fun contentType() = contentType.toMediaType()
            override fun source(): BufferedSource = Buffer().write(delivered)
        }
        val builder = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        if (range == 0L) {
            builder.code(200).message("OK")
        } else {
            builder.code(206).message("Partial Content")
                .header(
                    "Content-Range",
                    contentRangeOverride ?: "bytes $range-${content.size - 1}/${content.size}",
                )
        }
        etag?.let { builder.header("ETag", it) }
        return builder.body(body).build()
    }
}
