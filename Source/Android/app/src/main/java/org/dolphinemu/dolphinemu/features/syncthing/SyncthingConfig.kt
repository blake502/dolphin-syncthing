// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.syncthing

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import org.dolphinemu.dolphinemu.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale

internal enum class SaveFolder(val path: String, val label: Int) {
    GAMECUBE("GC", R.string.syncthing_gamecube),
    WII("Wii/title", R.string.syncthing_wii),
    STATES("StateSaves", R.string.syncthing_states)
}

internal data class SyncthingConfig(val peer: String, val folderIds: Map<SaveFolder, String>) {
    val isPaired: Boolean
        get() = peer.isNotEmpty() && folderIds.isNotEmpty() && validationError() == null

    fun validationError(): Int? = when {
        folderIds.isNotEmpty() && peer.isEmpty() -> R.string.syncthing_device_required
        folderIds.values.distinct().size != folderIds.size -> R.string.syncthing_duplicate_folders
        else -> null
    }

    fun save(context: Context) {
        preferences(context).edit {
            putString("peer", peer)
            for (folder in SaveFolder.entries) {
                putString(folder.name, folderIds[folder].orEmpty())
            }
        }
    }

    fun apply(api: SyncthingApi, root: File, localId: String): String {
        val peerId = if (peer.isEmpty()) "" else
            api.get("svc/deviceid?id=${Uri.encode(peer)}").optString("id")
        if (peer.isNotEmpty() && (peerId.isEmpty() || peerId == localId)) {
            throw SyncthingException(R.string.syncthing_invalid_device)
        }

        val config = api.get("config")
        val devices = config.getJSONArray("devices").objects()
        val localDevice = devices.first { it.getString("deviceID") == localId }
        val newDevices = JSONArray().put(localDevice.put("paused", false))
        if (peerId.isNotEmpty()) {
            val device = devices.firstOrNull { it.getString("deviceID") == peerId }
                ?: api.get("config/defaults/device").put("deviceID", peerId)
            newDevices.put(device.put("paused", false).put("autoAcceptFolders", false))
        }

        val folders = config.getJSONArray("folders").objects().associateBy { it.getString("id") }
            .toMutableMap()
        for (folder in folders.values) {
            // Retain the ID-to-path binding and index when a share is disabled.
            folder.put("paused", true).put("devices", folderDevices(localId, ""))
        }
        val canonicalRoot = root.canonicalFile
        if (!canonicalRoot.isDirectory) throw IOException("Dolphin data directory is unavailable")
        for ((folder, id) in folderIds) {
            val path = File(canonicalRoot, folder.path)
            val existing = folders[id]
            if (path != path.canonicalFile ||
                (existing != null && existing.getString("path") != path.path)
            ) {
                throw SyncthingException(R.string.syncthing_folder_path_changed)
            }
            if (!path.isDirectory && !path.mkdirs()) {
                throw IOException("Cannot create ${folder.path}")
            }
            val share = existing ?: api.get("config/defaults/folder")
                .put("id", id)
                .put("path", path.path)
                .put("label", "Dolphin ${folder.path}")
                .put("ignorePerms", true)
                .put("versioning", JSONObject().put("type", "simple")
                    .put("params", JSONObject().put("keep", "5")))
            folders[id] = share.put("devices", folderDevices(localId, peerId)).put("paused", false)
        }

        config.put("devices", newDevices).put("folders", JSONArray(folders.values.toList()))
        config.getJSONObject("options").put("urAccepted", -1)
        api.put("config", config)
        return peerId
    }

    private fun folderDevices(localId: String, peerId: String): JSONArray {
        val devices = JSONArray().put(JSONObject().put("deviceID", localId))
        if (peerId.isNotEmpty()) devices.put(JSONObject().put("deviceID", peerId))
        return devices
    }

    companion object {
        private fun preferences(context: Context) =
            context.getSharedPreferences("syncthing", Context.MODE_PRIVATE)

        fun load(context: Context) = SyncthingConfig(
            preferences(context).getString("peer", "").orEmpty().uppercase(Locale.ROOT),
            SaveFolder.entries.mapNotNull { folder ->
                preferences(context).getString(folder.name, "")?.takeIf { it.isNotBlank() }
                    ?.let { folder to it }
            }.toMap()
        )

        fun localId(context: Context) = preferences(context).getString("localId", "").orEmpty()

        fun saveLocalId(context: Context, id: String) {
            preferences(context).edit { putString("localId", id) }
        }

        fun automatic(context: Context) = preferences(context).getBoolean("automatic", true)

        fun setAutomatic(context: Context, enabled: Boolean) {
            preferences(context).edit { putBoolean("automatic", enabled) }
        }

        fun uploadPending(context: Context) = preferences(context).getBoolean("uploadPending", false)

        fun setUploadPending(context: Context, pending: Boolean) {
            preferences(context).edit { putBoolean("uploadPending", pending) }
        }

        private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
    }
}

internal class SyncthingException(val messageId: Int) : IOException()
