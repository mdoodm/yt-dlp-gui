package io.github.mdoodm.ytdlpgui

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Downloads.init(this)
        ResumePositions.init(filesDir)
        Updater.checkIfDue(this)
    }
}
