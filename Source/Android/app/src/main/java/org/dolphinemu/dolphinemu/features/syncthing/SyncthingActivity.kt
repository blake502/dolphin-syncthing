// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.syncthing

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import org.dolphinemu.dolphinemu.R
import org.dolphinemu.dolphinemu.ui.main.ThemeProvider
import org.dolphinemu.dolphinemu.ui.theme.DolphinTheme
import org.dolphinemu.dolphinemu.utils.ThemeHelper
import java.util.Locale

internal class SyncthingActivity : AppCompatActivity(), ThemeProvider {
    override var themeId = 0
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        SyncthingService.start(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.setTheme(this)
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { DolphinTheme { SyncScreen() } }
    }

    override fun setTheme(themeId: Int) {
        super.setTheme(themeId)
        this.themeId = themeId
    }

    private fun start(config: SyncthingConfig) {
        config.save(this)
        val needed = buildList {
            if (config.peer.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
                add(Manifest.permission.ACCESS_LOCAL_NETWORK)
            }
            if (config.peer.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isEmpty()) SyncthingService.start(this) else permissions.launch(needed.toTypedArray())
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun SyncScreen() {
        val initial = remember { SyncthingConfig.load(this) }
        var peer by rememberSaveable { mutableStateOf(initial.peer) }
        var folderIds by rememberSaveable {
            mutableStateOf(ArrayList(SaveFolder.entries.map { initial.folderIds[it].orEmpty() }))
        }
        var automatic by rememberSaveable { mutableStateOf(SyncthingConfig.automatic(this)) }
        val status = SyncthingService.status.collectAsState().value
        val localId = SyncthingConfig.localId(this)
        val config = SyncthingConfig(peer.trim().uppercase(Locale.ROOT),
            SaveFolder.entries.mapIndexedNotNull { index, folder ->
                folderIds[index].trim().takeIf { it.isNotEmpty() }?.let { folder to it }
            }.toMap())
        val validation = config.validationError()

        Scaffold(topBar = {
            TopAppBar(title = { Text(stringResource(R.string.syncthing_title)) }, navigationIcon = {
                IconButton(onClick = { finish() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.syncthing_back))
                }
            })
        }) { insets ->
            Column(
                Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.syncthing_intro))
                Row(
                    Modifier.fillMaxWidth().toggleable(value = automatic, role = Role.Switch,
                        onValueChange = {
                            automatic = it
                            SyncthingConfig.setAutomatic(this@SyncthingActivity, it)
                        }),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.syncthing_automatic), Modifier.weight(1f))
                    Switch(checked = automatic, onCheckedChange = null)
                }
                val statusMessage = if (status.message == R.string.syncthing_up_to_date)
                    R.string.syncthing_sync_complete else status.message
                Text(stringResource(statusMessage),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleMedium)
                if (localId.isNotEmpty()) {
                    Text(stringResource(R.string.syncthing_device_id, localId))
                    TextButton(onClick = {
                        getSystemService(ClipboardManager::class.java).setPrimaryClip(
                            ClipData.newPlainText(getString(R.string.syncthing_title), localId)
                        )
                    }) { Text(stringResource(R.string.syncthing_copy_id)) }
                }
                OutlinedTextField(peer, { peer = it }, Modifier.fillMaxWidth(),
                    enabled = !status.busy, singleLine = true,
                    label = { Text(stringResource(R.string.syncthing_peer)) },
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
                Text(stringResource(R.string.syncthing_folders_help))
                for ((index, folder) in SaveFolder.entries.withIndex()) {
                    OutlinedTextField(folderIds[index], { value ->
                        folderIds = ArrayList(folderIds).apply { set(index, value) }
                    }, Modifier.fillMaxWidth(), enabled = !status.busy, singleLine = true,
                        label = { Text(stringResource(folder.label)) },
                        supportingText = {
                            val message = status.folders[folder]
                            Text(if (message == null) folder.path else stringResource(message))
                        }, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
                }
                if (validation != null) {
                    Text(stringResource(validation), color = MaterialTheme.colorScheme.error)
                }
                Button(onClick = {
                    if (status.busy) SyncthingService.stop(this@SyncthingActivity) else start(config)
                }, enabled = status.message != R.string.syncthing_stopping && (status.busy || validation == null)) {
                    Text(stringResource(if (status.busy) R.string.syncthing_stop else R.string.syncthing_start))
                }
            }
        }
    }

    companion object {
        fun launch(context: Context) {
            context.startActivity(Intent(context, SyncthingActivity::class.java))
        }
    }
}
