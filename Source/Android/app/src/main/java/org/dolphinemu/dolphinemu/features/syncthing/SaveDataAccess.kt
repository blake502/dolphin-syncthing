// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.syncthing

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal object SaveDataAccess {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var sync: SyncSession? = null
    private var engine: EngineRun? = null
    private var stopping = false
    private var localUsers = 0
    @Volatile var saveGeneration = 0L
        private set

    class SyncSession

    class EngineRun(val saveGeneration: Long) {
        private val stop = CountDownLatch(1)
        val stopped = CountDownLatch(1)

        fun requestStop() = stop.countDown()
        fun awaitStop(milliseconds: Long) = stop.await(milliseconds, TimeUnit.MILLISECONDS)
    }

    fun beginSync(session: SyncSession, afterGame: Boolean): Boolean = lock.withLock {
        if (sync != null || (localUsers != 0 && !afterGame)) return@withLock false
        sync = session
        true
    }

    fun requestStop(session: SyncSession): Unit = lock.withLock {
        if (sync === session) requestStop()
    }

    private fun requestStop() {
        stopping = true
        engine?.requestStop()
        changed.signalAll()
    }

    fun endSync(session: SyncSession) = lock.withLock {
        check(sync === session && engine == null)
        sync = null
        stopping = false
    }

    fun awaitEngineRun(session: SyncSession, timeoutMillis: Long, onPaused: () -> Unit): EngineRun? =
        lock.withLock {
            check(sync === session && engine == null)
            if (!stopping && localUsers != 0) onPaused()
            var remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            while (!stopping && localUsers != 0 && remaining > 0) {
                remaining = changed.awaitNanos(remaining)
            }
            if (stopping || localUsers != 0) null else EngineRun(saveGeneration).also { engine = it }
        }

    fun endEngineRun(run: EngineRun) = lock.withLock {
        check(engine === run)
        engine = null
        run.stopped.countDown()
    }

    // Call from a worker. Syncthing must exit before Dolphin reads or writes the live saves.
    fun <T> useLocally(action: () -> T): T {
        val run = lock.withLock {
            localUsers++
            saveGeneration++
            if (sync != null) requestStop()
            engine
        }
        try {
            run?.stopped?.await()
            SyncthingService.invalidateVerification()
            return action()
        } finally {
            lock.withLock {
                localUsers--
                changed.signalAll()
            }
        }
    }
}
