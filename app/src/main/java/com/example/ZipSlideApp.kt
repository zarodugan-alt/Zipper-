package com.example

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ZipSlideApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        appScope.launch(Dispatchers.Default) {
            // VolumeRepository is created lazily off the main thread so app start stays fast.
            container.volumes.onMountChanged().collect {
                container.zips.requestScan(force = true)
            }
        }
    }
}
