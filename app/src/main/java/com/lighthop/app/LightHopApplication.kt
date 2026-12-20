package com.lighthop.app

import android.app.Application
import com.lighthop.app.data.repository.InstallGuard
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

@HiltAndroidApp
class LightHopApplication : Application() {

    @Inject lateinit var installGuard: InstallGuard

    override fun onCreate() {
        super.onCreate()
        // Install-generation guard + built-in seeding must finish before repositories read
        // restored data or the UI observes policy. Fast: one marker file and a small table read.
        runBlocking {
            withContext(Dispatchers.IO) { installGuard.ensureInitialized() }
        }
    }
}
