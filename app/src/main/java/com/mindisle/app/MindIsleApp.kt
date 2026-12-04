package com.mindisle.app

import android.app.Application
import com.mindisle.app.data.db.AppDatabase

class MindIsleApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppDatabase.get(this)
    }
}
