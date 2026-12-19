package com.graphium.recorder

import android.app.Application
import com.graphium.recorder.data.RecorderPreferences
import com.graphium.recorder.data.RecordingsRepository

class GrecorderApp : Application() {
    lateinit var preferences: RecorderPreferences
        private set
    lateinit var repository: RecordingsRepository
        private set

    override fun onCreate() {
        super.onCreate()
        preferences = RecorderPreferences(this)
        repository = RecordingsRepository(this)
    }
}
