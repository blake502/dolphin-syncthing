// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.syncthing

import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ContextThemeWrapper
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.dolphinemu.dolphinemu.R

internal object SyncthingLaunchPrompt {
    private var prompt: AlertDialog? = null

    fun confirm(activity: FragmentActivity, wait: () -> Unit, launch: () -> Unit) {
        if ((!SyncthingService.automaticConfigured(activity) && !SyncthingService.status.value.busy) ||
            SyncthingService.isFresh(activity)
        ) {
            launch()
            return
        }
        if (prompt != null) return
        SyncthingService.startIfNeeded(activity)
        val dialogContext = if (activity is AppCompatActivity) activity
            else ContextThemeWrapper(activity, R.style.Theme_Dolphin_Main)
        val dialog = MaterialAlertDialogBuilder(dialogContext)
            .setTitle(R.string.syncthing_launch_title)
            .setMessage(R.string.syncthing_launch_message)
            .setNegativeButton(R.string.syncthing_wait) { _, _ -> wait() }
            .setPositiveButton(R.string.syncthing_play_local) { _, _ -> launch() }
            .setOnCancelListener { wait() }
            .create()
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) = dialog.dismiss()
        }
        prompt = dialog
        dialog.setOnDismissListener {
            activity.lifecycle.removeObserver(observer)
            prompt = null
        }
        activity.lifecycle.addObserver(observer)
        dialog.show()
    }
}
