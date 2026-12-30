package com.echoflow.app

import android.app.Application
import com.echoflow.app.data.audio.TtsSpeaker
import com.echoflow.app.data.local.EchoDatabase
import com.echoflow.app.data.local.StorageHygieneManager
import com.echoflow.app.data.remote.AiApiClient
import com.echoflow.app.data.settings.SettingsRepository
import com.echoflow.app.util.CrashLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class EchoApplication : Application() {
    lateinit var database: EchoDatabase
        private set
    lateinit var settings: SettingsRepository
        private set
    lateinit var apiClient: AiApiClient
        private set
    lateinit var tts: TtsSpeaker
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        CrashLogger.install(this)
        database = EchoDatabase.getInstance(this)
        settings = SettingsRepository(this)
        apiClient = AiApiClient(database.echoDao(), settings)
        tts = TtsSpeaker(this)

        // 后台静默维护缓存（硬上限 300MB，不触碰用户照片/词库/统计）
        appScope.launch {
            val played = runCatching { settings.settingsFlow.first().playedEpisodeUrls }.getOrDefault(emptySet())
            StorageHygieneManager.runMaintenance(this@EchoApplication, database.echoDao(), played)
        }
    }

    override fun onTerminate() {
        tts.shutdown()
        super.onTerminate()
    }
}
