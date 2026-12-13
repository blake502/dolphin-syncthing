// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.syncthing

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.dolphinemu.dolphinemu.R
import org.dolphinemu.dolphinemu.utils.DirectoryInitialization
import org.dolphinemu.dolphinemu.utils.Log
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread

internal class SyncthingService : Service() {
    private enum class Request(val action: String) {
        AUTOMATIC("org.dolphinemu.dolphinemu.syncthing.START"),
        MANUAL("org.dolphinemu.dolphinemu.syncthing.SYNC_NOW"),
        AFTER_GAME("org.dolphinemu.dolphinemu.syncthing.AFTER_GAME")
    }

    private var active: SaveDataAccess.SyncSession? = null
    private var activeAfterGame = false
    private var afterGameQueued = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val request = Request.entries.firstOrNull { it.action == intent?.action }
        if (request == null) {
            afterGameQueued = false
            stopSession()
            return START_NOT_STICKY
        }
        if (active != null) {
            if (request == Request.AFTER_GAME && !activeAfterGame) afterGameQueued = true
            return START_NOT_STICKY
        }

        try {
            promoteToForeground()
        } catch (e: RuntimeException) {
            mutableStatus.value = Status(R.string.syncthing_start_failed)
            Log.error("[Syncthing] Cannot start foreground service: $e")
            stopSelf()
            return START_NOT_STICKY
        }

        startSession(request)
        return START_NOT_STICKY
    }

    private fun startSession(request: Request) {
        val afterGame = request == Request.AFTER_GAME
        val session = SaveDataAccess.SyncSession()
        if (!SaveDataAccess.beginSync(session, afterGame)) {
            mutableStatus.value = stoppedStatus(R.string.syncthing_data_in_use)
            stopSelf()
            return
        }
        active = session
        activeAfterGame = afterGame
        mutableStatus.value = Status(R.string.syncthing_starting, busy = true)
        thread(name = "Syncthing") {
            val result = try {
                runSession(session, request)
            } catch (e: SyncthingException) {
                Status(e.messageId)
            } catch (e: Exception) {
                Log.error("[Syncthing] $e")
                Status(R.string.syncthing_start_failed)
            }
            ContextCompat.getMainExecutor(this).execute {
                SaveDataAccess.endSync(session)
                active = null
                if (afterGameQueued) {
                    afterGameQueued = false
                    startSession(Request.AFTER_GAME)
                } else {
                    mutableStatus.value =
                        if (result.verifiedAt != null && result.freshForMillis() == 0L) stoppedStatus()
                        else result
                    stopSelf()
                }
            }
        }
    }

    override fun onDestroy() {
        afterGameQueued = false
        active?.let(SaveDataAccess::requestStop)
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        afterGameQueued = false
        active?.let(SaveDataAccess::requestStop)
        stopSelf()
    }

    private fun stopSession() {
        val session = active
        if (session == null) {
            stopSelf()
        } else {
            mutableStatus.value = Status(R.string.syncthing_stopping, busy = true)
            SaveDataAccess.requestStop(session)
        }
    }

    private fun runSession(session: SaveDataAccess.SyncSession, request: Request): Status {
        val run = SaveDataAccess.awaitEngineRun(session, SESSION_MILLIS) {
            mutableStatus.value = Status(R.string.syncthing_paused_for_game, busy = true)
        } ?: return stoppedStatus()
        try {
            mutableStatus.value = Status(R.string.syncthing_starting, busy = true)
            return runSyncthing(run, request)
        } finally {
            SaveDataAccess.endEngineRun(run)
        }
    }

    private fun runSyncthing(run: SaveDataAccess.EngineRun, request: Request): Status {
        if (run.awaitStop(0)) return stoppedStatus()
        val timeoutMillis = SESSION_MILLIS.takeUnless { request == Request.MANUAL }
        val deadline = timeoutMillis?.let { SystemClock.elapsedRealtime() + it }
        val config = SyncthingConfig.load(this)
        config.validationError()?.let { throw SyncthingException(it) }
        val root = File(DirectoryInitialization.getUserDirectory())
        val home = File(noBackupFilesDir, "syncthing")
        if (!home.isDirectory && !home.mkdir()) throw IOException("Cannot create Syncthing home")
        val socket = File(home, "api.sock")
        val key = ByteArray(32).apply { SecureRandom().nextBytes(this) }
            .joinToString("") { "%02x".format(it) }
        val api = SyncthingApi(socket, key)
        val executable = File(applicationInfo.nativeLibraryDir, "libdolphin_syncthing.so")
        val process = ProcessBuilder(
            executable.path, "serve", "--home=${home.path}", "--paused", "--no-browser",
            "--no-restart", "--no-upgrade", "--no-port-probing", "--log-file=-"
        ).redirectErrorStream(true).apply {
            environment()["HOME"] = home.path
            environment()["STGUIADDRESS"] = "unix://${socket.path}"
            environment()["STGUIAPIKEY"] = key
            environment()["STMONITORED"] = "1"
            environment()["SQLITE_TMPDIR"] = cacheDir.path
        }.start()
        var multicastLock: WifiManager.MulticastLock? = null
        var scan: FutureTask<Unit>? = null
        try {
            process.outputStream.close()
            thread(name = "Syncthing log", isDaemon = true) {
                try {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { Log.debug("[Syncthing] $it") }
                    }
                } catch (_: IOException) {
                    // The pipe may close during shutdown.
                }
            }
            val localId = waitForApi(run, process, api) ?: return stoppedStatus()
            SyncthingConfig.saveLocalId(this, localId)
            if (run.awaitStop(0)) return stoppedStatus()
            if (!config.isPaired) return Status(R.string.syncthing_ready_to_pair)
            if (config.folderIds.isNotEmpty()) {
                // Keep local discovery available while Wi-Fi filters multicast traffic.
                multicastLock = runCatching {
                    applicationContext.getSystemService(WifiManager::class.java)
                        ?.createMulticastLock(CHANNEL)?.apply { acquire() }
                }.onFailure { Log.debug("[Syncthing] Wi-Fi multicast unavailable: $it") }.getOrNull()
            }
            val progress = SyncthingProgress(api)
            progress.subscribe()
            val peer = config.apply(api, root, localId)
            scan = FutureTask<Unit> {
                for (folder in config.folderIds.values) {
                    if (run.awaitStop(0)) break
                    api.scan(folder, timeoutMillis?.toInt() ?: 0)
                }
            }.also { task -> thread(name = "Syncthing scan", isDaemon = true) { task.run() } }
            var previous: SyncthingProgress.Snapshot? = null
            do {
                if (!process.isRunning()) throw IOException("Syncthing exited: ${process.exitValue()}")
                if (run.awaitStop(0)) return stoppedStatus()
                val scanned = scan.isDone
                if (scanned) scan.get()
                val current = try {
                    progress.read(config, peer, scanned)
                } catch (e: IOException) {
                    Log.debug("[Syncthing] Could not read sync status: $e")
                    SyncthingProgress.Result(R.string.syncthing_status_unavailable, emptyMap(), null)
                }
                if (run.awaitStop(0)) return stoppedStatus()
                if (current.snapshot != null && current.snapshot == previous) {
                    SyncthingConfig.setUploadPending(this, false)
                    return Status(R.string.syncthing_up_to_date, folders = current.folders,
                        verifiedAt = SystemClock.elapsedRealtime(), saveGeneration = run.saveGeneration)
                }
                previous = current.snapshot
                val latest = Status(current.message, busy = true, folders = current.folders)
                mutableStatus.value = latest
                val remaining = deadline?.minus(SystemClock.elapsedRealtime())
                if (remaining != null && remaining <= 0) {
                    val message = when {
                        SyncthingConfig.uploadPending(this) -> R.string.syncthing_upload_pending
                        latest.message == R.string.syncthing_syncing -> R.string.syncthing_incomplete
                        else -> latest.message
                    }
                    return latest.copy(message = message, busy = false)
                }
            } while (!run.awaitStop(minOf(POLL_MILLIS, remaining ?: POLL_MILLIS)))
        } catch (e: IOException) {
            if (!run.awaitStop(0)) throw e
        } finally {
            run.requestStop()
            scan?.cancel(true)
            try {
                stopSyncthing(process, api)
            } finally {
                multicastLock?.release()
            }
        }
        return stoppedStatus()
    }

    private fun waitForApi(session: SaveDataAccess.EngineRun, process: Process, api: SyncthingApi): String? {
        val deadline = SystemClock.elapsedRealtime() + 25_000
        var lastError: IOException? = null
        while (!session.awaitStop(0) && process.isRunning() && SystemClock.elapsedRealtime() < deadline) {
            try {
                return api.get("system/status").getString("myID")
            } catch (e: IOException) {
                lastError = e
                if (session.awaitStop(150)) return null
            }
        }
        if (session.awaitStop(0)) return null
        throw IOException("Syncthing did not start: ${lastError?.message.orEmpty()}", lastError)
    }

    private fun stoppedStatus(message: Int = R.string.syncthing_stopped) = Status(
        if (SyncthingConfig.uploadPending(this)) R.string.syncthing_upload_pending else message
    )

    private fun stopSyncthing(process: Process, api: SyncthingApi) {
        if (!process.isRunning()) return
        runCatching { api.shutdown() }
        val deadline = SystemClock.elapsedRealtime() + 1_500
        while (process.isRunning() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50)
        if (!process.isRunning()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            process.destroyForcibly()
        } else {
            process.destroy()
        }
        process.waitFor()
    }

    private fun Process.isRunning() = try {
        exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    }

    private fun promoteToForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.syncthing_title), NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, SyncthingActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 0, Intent(this, javaClass).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(getString(R.string.syncthing_title))
            .setContentText(getString(R.string.syncthing_notification))
            .setContentIntent(open)
            .addAction(0, getString(R.string.syncthing_stop), stop)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    data class Status(
        val message: Int,
        val busy: Boolean = false,
        val folders: Map<SaveFolder, Int> = emptyMap(),
        val verifiedAt: Long? = null,
        val saveGeneration: Long = 0
    ) {
        fun freshForMillis(): Long {
            val verified = verifiedAt ?: return 0
            if (saveGeneration != SaveDataAccess.saveGeneration) return 0
            return (FRESH_MILLIS - (SystemClock.elapsedRealtime() - verified)).coerceAtLeast(0)
        }
    }

    companion object {
        private const val CHANNEL = "syncthing"
        private const val NOTIFICATION_ID = 5301
        private const val SESSION_MILLIS = 60_000L
        private const val POLL_MILLIS = 2_000L
        private const val FRESH_MILLIS = 120_000L
        private const val ACTION_STOP = "org.dolphinemu.dolphinemu.syncthing.STOP"
        private val mutableStatus = MutableStateFlow(Status(R.string.syncthing_stopped))
        val status = mutableStatus.asStateFlow()

        fun start(context: Context) {
            requestStart(context, Request.MANUAL)
        }

        fun startIfNeeded(context: Context) {
            if (automaticConfigured(context) && !status.value.busy && !isFresh(context)) {
                requestStart(context, Request.AUTOMATIC)
            }
        }

        fun automaticConfigured(context: Context) =
            SyncthingConfig.automatic(context) && SyncthingConfig.load(context).isPaired

        fun isFresh(context: Context) = status.value.freshForMillis() > 0 &&
                !SyncthingConfig.uploadPending(context)

        fun invalidateVerification() {
            mutableStatus.update {
                if (it.verifiedAt != null) Status(R.string.syncthing_check_needed) else it
            }
        }

        fun gameStarted(context: Context) {
            if (automaticConfigured(context)) {
                SyncthingConfig.setUploadPending(context, true)
                mutableStatus.value = Status(R.string.syncthing_paused_for_game)
            }
        }

        fun gameClosed(context: Context) {
            if (automaticConfigured(context) && SyncthingConfig.uploadPending(context)) {
                requestStart(context, Request.AFTER_GAME)
            }
        }

        private fun requestStart(context: Context, request: Request) {
            val current = status.value
            if (current.busy && request != Request.AFTER_GAME) return
            if (!current.busy) mutableStatus.value = Status(R.string.syncthing_starting, busy = true)
            try {
                ContextCompat.startForegroundService(context,
                    Intent(context, SyncthingService::class.java).setAction(request.action))
            } catch (e: IllegalStateException) {
                Log.debug("[Syncthing] Foreground start unavailable: $e")
                if (!current.busy) mutableStatus.value = Status(
                    if (SyncthingConfig.uploadPending(context)) R.string.syncthing_upload_pending
                    else R.string.syncthing_start_failed
                )
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, SyncthingService::class.java).setAction(ACTION_STOP))
        }
    }
}
