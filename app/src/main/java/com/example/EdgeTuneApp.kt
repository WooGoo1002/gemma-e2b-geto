package com.example

import android.app.Application
import android.content.Context
import com.example.data.local.EdgeTuneDatabase
import com.example.data.local.EdgeTuneRepository
import com.example.data.local.SettingsStore
import com.example.engine.LiteRtLmRunner
import com.example.model.LocalServerState
import com.example.model.ModelImportState
import com.example.server.LocalApiServerManager
import kotlinx.coroutines.flow.MutableStateFlow

class EdgeTuneContainer(appContext: Context) {
    val settingsStore = SettingsStore(appContext)
    val repository = EdgeTuneRepository(
        EdgeTuneDatabase.getInstance(appContext).edgeTuneDao()
    )
    val runner = LiteRtLmRunner(appContext)
    val modelState = MutableStateFlow<ModelImportState>(ModelImportState.Unloaded)
    val tuningConfig = MutableStateFlow(settingsStore.loadTuningConfig())
    val serverConfig = MutableStateFlow(settingsStore.loadServerConfig())
    val serverState = MutableStateFlow(LocalServerState())
    val apiServerManager = LocalApiServerManager(
        context = appContext,
        runner = runner,
        modelState = modelState,
        tuningConfig = tuningConfig,
        serverConfig = serverConfig,
        serverState = serverState
    )

    init {
        runner.findExistingImportedModel()?.let { existing ->
            modelState.value = ModelImportState.Ready(
                fileName = existing.fileName,
                localPath = existing.localPath,
                sizeBytes = existing.sizeBytes
            )
        }
    }
}

class EdgeTuneApp : Application() {
    val container: EdgeTuneContainer by lazy { EdgeTuneContainer(this) }
}

