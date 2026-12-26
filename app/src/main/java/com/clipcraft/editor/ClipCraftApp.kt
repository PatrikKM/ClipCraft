package com.clipcraft.editor

import android.app.Application
import com.clipcraft.editor.data.AppPreferences
import com.clipcraft.editor.data.RecentExportsRepository
import com.clipcraft.editor.data.SharedPrefsKeyValueStorage
import com.clipcraft.editor.engine.storage.MediaStorePublisher

class ClipCraftApp : Application() {
    lateinit var appPreferences: AppPreferences
        private set

    lateinit var recentExportsRepository: RecentExportsRepository
        private set

    override fun onCreate() {
        super.onCreate()
        val appContext = this
        Thread({ MediaStorePublisher.cleanupOrphanTempFiles(appContext) }, "clipcraft-cleanup").start()
        appPreferences = AppPreferences(
            SharedPrefsKeyValueStorage(this, "clipcraft_prefs")
        )
        recentExportsRepository = RecentExportsRepository.create(this)
    }
}
