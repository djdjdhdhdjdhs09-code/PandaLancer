package com.panda.lancer.data

import java.net.HttpURLConnection
import java.net.URL

object Http {
    fun open(url: String, timeoutMs: Int = 20_000): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "PandaLancer/1.0")
        return c
    }

    fun getText(url: String, headers: Map<String, String> = emptyMap()): String {
        val c = open(url)
        try {
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            check(code in 200..299) { "HTTP $code for $url" }
            return text
        } finally {
            c.disconnect()
        }
    }

    fun post(url: String, body: String, contentType: String): Pair<Int, String> {
        val c = open(url)
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", contentType)
            c.setRequestProperty("Accept", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            return code to text
        } finally {
            c.disconnect()
        }
    }
}
