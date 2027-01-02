package com.mahmoudadel.masbrowser.phone

import android.util.Log
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.Locale

/**
 * The fallback for screens that are not Android: any DLNA renderer on the network is found with
 * SSDP, told where the file is, and asked to play it. Nothing here tries to get around a screen
 * that refuses DLNA or a protected stream; it only uses what the screen advertises.
 */
object Dlna {

    private const val TAG = "MasPhone/Dlna"
    private const val SEARCH = "M-SEARCH * HTTP/1.1\r\n" +
        "HOST: 239.255.255.250:1900\r\n" +
        "MAN: \"ssdp:discover\"\r\n" +
        "MX: 2\r\n" +
        "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"

    data class Renderer(val name: String, val controlUrl: String)

    fun discover(timeoutMs: Int): List<Renderer> {
        val locations = LinkedHashSet<String>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket()
            socket.soTimeout = 500
            val payload = SEARCH.toByteArray(Charsets.UTF_8)
            val target = InetAddress.getByName("239.255.255.250")
            socket.send(DatagramPacket(payload, payload.size, target, 1900))
            val deadline = System.currentTimeMillis() + timeoutMs
            val buffer = ByteArray(4096)
            while (System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (t: Throwable) {
                    continue
                }
                val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                for (line in text.split("\r\n")) {
                    if (!line.lowercase(Locale.US).startsWith("location:")) continue
                    val location = line.substringAfter(':').trim()
                    if (location.startsWith("http")) locations.add(location)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "discovery failed", t)
        } finally {
            try { socket?.close() } catch (t: Throwable) {}
        }
        val out = ArrayList<Renderer>()
        for (location in locations) {
            val renderer = describe(location)
            if (renderer != null) out.add(renderer)
        }
        return out
    }

    private fun describe(location: String): Renderer? {
        val body = fetch(location) ?: return null
        var name = ""
        var control = ""
        var serviceType = ""
        try {
            val parser = Xml.newPullParser()
            parser.setInput(StringReader(body))
            var event = parser.eventType
            var current = ""
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    current = parser.name.substringAfter(':')
                    if (current == "service") {
                        serviceType = ""
                        control = ""
                    }
                } else if (event == XmlPullParser.TEXT) {
                    val text = parser.text?.trim() ?: ""
                    if (text.isNotEmpty()) {
                        when (current) {
                            "friendlyName" -> if (name.isEmpty()) name = text
                            "serviceType" -> serviceType = text
                            "controlURL" -> control = text
                        }
                    }
                } else if (event == XmlPullParser.END_TAG && parser.name.substringAfter(':') == "service") {
                    if (serviceType.contains("AVTransport") && control.isNotEmpty()) {
                        return Renderer(name.ifBlank { "شاشة DLNA" }, absolute(location, control))
                    }
                }
                event = parser.next()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "cannot read description", t)
        }
        if (control.isNotEmpty()) return Renderer(name.ifBlank { "شاشة DLNA" }, absolute(location, control))
        return null
    }

    private fun absolute(base: String, path: String): String {
        if (path.startsWith("http")) return path
        val url = try { URL(base) } catch (t: Throwable) { return path }
        return URL(url.protocol, url.host, url.port, if (path.startsWith("/")) path else "/" + path).toString()
    }

    private fun fetch(location: String): String? {
        val connection = try {
            URL(location).openConnection() as HttpURLConnection
        } catch (t: Throwable) {
            return null
        }
        return try {
            connection.connectTimeout = 2500
            connection.readTimeout = 3000
            connection.requestMethod = "GET"
            BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { it.readText() }
        } catch (t: Throwable) {
            null
        } finally {
            try { connection.disconnect() } catch (t: Throwable) {}
        }
    }

    /** Stop what is playing, hand the screen the address of the file, then press play. */
    fun play(renderer: Renderer, mediaUrl: String, title: String, mime: String): Boolean {
        val clean = mime.ifBlank { "video/mp4" }
        val meta = didl(title, mediaUrl, clean)
        val stopped = soap(renderer.controlUrl, "Stop",
            "<InstanceID>0</InstanceID>")
        val set = soap(renderer.controlUrl, "SetAVTransportURI",
            "<InstanceID>0</InstanceID><CurrentURI>" + escape(mediaUrl) + "</CurrentURI>" +
                "<CurrentURIMetaData>" + escape(meta) + "</CurrentURIMetaData>")
        val started = soap(renderer.controlUrl, "Play",
            "<InstanceID>0</InstanceID><Speed>1</Speed>")
        Log.i(TAG, "dlna stop=" + stopped + " set=" + set + " play=" + started)
        return set && started
    }

    private fun didl(title: String, url: String, mime: String): String {
        val klass = when {
            mime.startsWith("audio/") -> "object.item.audioItem.musicTrack"
            mime.startsWith("image/") -> "object.item.imageItem.photo"
            else -> "object.item.videoItem"
        }
        return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
            "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
            "<item id=\"0\" parentID=\"-1\" restricted=\"1\">" +
            "<dc:title>" + escape(title.ifBlank { "Mas Browser" }) + "</dc:title>" +
            "<upnp:class>" + klass + "</upnp:class>" +
            "<res protocolInfo=\"http-get:*:" + clean(mime) + ":*\">" + escape(url) + "</res>" +
            "</item></DIDL-Lite>"
    }

    private fun clean(mime: String): String = if (mime.isBlank()) "video/mp4" else mime

    private fun soap(controlUrl: String, action: String, arguments: String): Boolean {
        val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
            "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>" +
            "<u:" + action + " xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">" +
            arguments + "</u:" + action + "></s:Body></s:Envelope>"
        val connection = try {
            URL(controlUrl).openConnection() as HttpURLConnection
        } catch (t: Throwable) {
            return false
        }
        return try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.connectTimeout = 3000
            connection.readTimeout = 5000
            connection.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            connection.setRequestProperty("SOAPACTION", "\"urn:schemas-upnp-org:service:AVTransport:1#" + action + "\"")
            val bytes = body.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            code in 200..299
        } catch (t: Throwable) {
            Log.w(TAG, "soap " + action + " failed", t)
            false
        } finally {
            try { connection.disconnect() } catch (t: Throwable) {}
        }
    }

    private fun escape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
