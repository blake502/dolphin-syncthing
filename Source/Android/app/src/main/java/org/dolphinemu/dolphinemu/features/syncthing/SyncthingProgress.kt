// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.syncthing

import android.net.Uri
import org.dolphinemu.dolphinemu.R

internal class SyncthingProgress(private val api: SyncthingApi) {
    private var eventId = 0L
    private var connection = 0L
    private var advertisedSequences = emptyMap<String, Long>()

    // Call before sharing folders so that the API subscribes before the peer can connect.
    fun subscribe() {
        api.peerEvents(eventId)
    }

    data class Snapshot(val connection: Long, val sequences: Map<SaveFolder, Pair<Long, Long>>)

    data class Result(val message: Int, val folders: Map<SaveFolder, Int>, val snapshot: Snapshot?)

    fun read(config: SyncthingConfig, peer: String, scanned: Boolean): Result {
        readPeerEvents(peer)
        val connected = api.get("system/connections").getJSONObject("connections")
            .optJSONObject(peer)?.optBoolean("connected") == true
        val sequences = mutableMapOf<SaveFolder, Pair<Long, Long>>()
        val folders = config.folderIds.mapValues { (folder, id) ->
            val encodedId = Uri.encode(id)
            val local = api.get("db/status?folder=$encodedId")
            when {
                local.optString("error").isNotEmpty() || local.optInt("errors") > 0 ->
                    R.string.syncthing_folder_error
                !scanned || local.optString("state") != "idle" -> R.string.syncthing_syncing
                !connected -> R.string.syncthing_waiting_for_peer
                else -> {
                    val remote = api.get("db/completion?folder=$encodedId&device=$peer")
                    val advertised = advertisedSequences[id]
                    val remoteSequence = remote.optLong("sequence", -1)
                    when {
                        remote.optString("remoteState") in setOf("notSharing", "paused") ->
                            R.string.syncthing_waiting_for_share
                        remote.optString("remoteState") == "valid" && advertised != null &&
                                remoteSequence >= advertised && local.optInt("needTotalItems", -1) == 0 &&
                                local.optInt("needDeletes") == 0 && remote.optInt("needItems", -1) == 0 &&
                                remote.optInt("needDeletes") == 0 -> {
                            sequences[folder] = local.getLong("sequence") to remoteSequence
                            R.string.syncthing_up_to_date
                        }
                        else -> R.string.syncthing_syncing
                    }
                }
            }
        }
        val message = when {
            R.string.syncthing_folder_error in folders.values -> R.string.syncthing_folder_error
            R.string.syncthing_waiting_for_share in folders.values -> R.string.syncthing_waiting_for_share
            R.string.syncthing_waiting_for_peer in folders.values -> R.string.syncthing_waiting_for_peer
            else -> R.string.syncthing_syncing
        }
        val snapshot = if (sequences.size == config.folderIds.size) Snapshot(connection, sequences) else null
        return Result(message, folders, snapshot)
    }

    private fun readPeerEvents(peer: String) {
        val events = api.peerEvents(eventId)
        for (i in 0 until events.length()) {
            val event = events.getJSONObject(i)
            eventId = event.getLong("id")
            val data = event.getJSONObject("data")
            when {
                event.getString("type") == "ClusterConfigReceived" && data.optString("device") == peer -> {
                    val folders = data.optJSONObject("folderSequences")
                    advertisedSequences = folders?.keys()?.asSequence()
                        ?.associateWith { folders.getLong(it) }.orEmpty()
                    connection++
                }
                event.getString("type") == "DeviceDisconnected" && data.optString("id") == peer -> {
                    advertisedSequences = emptyMap()
                    connection++
                }
            }
        }
    }
}
