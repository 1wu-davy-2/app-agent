package com.mindisle.app

import android.app.Application
import com.mindisle.app.data.db.AppDatabase
import com.mindisle.app.util.CrashLogger

class MindIsleApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // 崩溃日志必须最先安装，捕获后续初始化过程中的异常
        CrashLogger.install(this)
        AppDatabase.get(this)
    }
}
