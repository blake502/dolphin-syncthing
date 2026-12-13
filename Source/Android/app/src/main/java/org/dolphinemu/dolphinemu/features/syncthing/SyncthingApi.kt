// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.syncthing

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException

internal class SyncthingApi(socket: File, private val key: String) {
    private val address = LocalSocketAddress(socket.path, LocalSocketAddress.Namespace.FILESYSTEM)

    fun get(path: String) = JSONObject(request("GET", path))

    fun put(path: String, body: JSONObject) {
        request("PUT", path, body.toString())
    }

    fun scan(folderId: String, timeoutMillis: Int) {
        request("POST", "db/scan?folder=${Uri.encode(folderId)}", timeoutMillis = timeoutMillis)
    }

    fun peerEvents(since: Long) = JSONArray(request("GET",
        "events?events=ClusterConfigReceived,DeviceDisconnected&timeout=0&since=$since"))

    fun shutdown() {
        request("POST", "system/shutdown")
    }

    private fun request(method: String, path: String, body: String = "", timeoutMillis: Int = 1_500): String {
        LocalSocket().use { socket ->
            socket.connect(address)
            socket.soTimeout = timeoutMillis
            val data = body.toByteArray(Charsets.UTF_8)
            // HTTP/1.0 gives the local client a response delimited by connection close.
            val headers = "$method /rest/$path HTTP/1.0\r\nHost: localhost\r\n" +
                    "X-API-Key: $key\r\nContent-Type: application/json\r\n" +
                    "Content-Length: ${data.size}\r\nConnection: close\r\n\r\n"
            socket.outputStream.write(headers.toByteArray(Charsets.US_ASCII))
            if (data.isNotEmpty()) socket.outputStream.write(data)
            val input = socket.inputStream.buffered()
            val status = input.readHeader().split(' ', limit = 3).getOrNull(1)?.toIntOrNull()
            if (status == null || status !in 200..299) {
                throw IOException("Syncthing $method $path returned HTTP $status")
            }
            while (input.readHeader().isNotEmpty()) {
                // The upstream HTTP server closes the connection after the response body.
            }
            return input.reader(Charsets.UTF_8).readText()
        }
    }

    private fun BufferedInputStream.readHeader(): String {
        val line = StringBuilder()
        repeat(8192) {
            when (val character = read()) {
                -1 -> throw EOFException("Incomplete response from Syncthing")
                '\n'.code -> return line.toString().trimEnd('\r')
                else -> line.append(character.toChar())
            }
        }
        throw IOException("Syncthing response header is too long")
    }
}
