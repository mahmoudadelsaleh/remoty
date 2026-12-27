package com.mahmoudadel.masbrowser.phone

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/** The TV's little HTTP API: /state, /key, /text, /url, all behind the PIN header. */
class Remote(val host: String, val port: Int, val pin: String) {

    fun get(path: String): JSONObject? = call("GET", path, null)

    fun post(path: String, body: JSONObject): JSONObject? = call("POST", path, body)

    private fun call(method: String, path: String, body: JSONObject?): JSONObject? {
        val connection = try {
            URL("http://" + host + ":" + port + path).openConnection() as HttpURLConnection
        } catch (t: Throwable) {
            return null
        }
        return try {
            connection.requestMethod = method
            connection.connectTimeout = 3000
            connection.readTimeout = 3000
            connection.setRequestProperty("X-Pin", pin)
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (body != null) {
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                val out: OutputStream = connection.outputStream
                out.write(bytes)
                out.flush()
                out.close()
            }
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
}
