package com.mahmoudadel.masbrowser.phone

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * The TV's plain HTTP control API. Every call is a GET with the PIN in the query string,
 * exactly as documented on http://ip:47820/, so there is no session and no handshake to
 * keep alive: a dropped connection is simply a failed call that can be retried.
 */
class Remote(val host: String, val port: Int, val pin: String) {

    fun control(path: String): JSONObject? {
        val separator = if (path.contains('?')) "&" else "?"
        return get(path + separator + "pin=" + encode(pin))
    }

    fun get(path: String): JSONObject? {
        val connection = try {
            URL("http://" + host + ":" + port + path).openConnection() as HttpURLConnection
        } catch (t: Throwable) {
            return null
        }
        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 3000
            connection.readTimeout = 4000
            connection.setRequestProperty("X-Pin", pin)
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = if (stream == null) "" else BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
            JSONObject(if (text.isBlank()) "{}" else text)
        } catch (t: Throwable) {
            null
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        fun encode(value: String): String = try {
            URLEncoder.encode(value, "UTF-8")
        } catch (t: Throwable) {
            value
        }
    }
}
