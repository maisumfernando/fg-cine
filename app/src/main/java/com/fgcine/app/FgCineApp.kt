package com.fgcine.app

import android.app.Application
import com.fgcine.app.diagnostics.CrashLog
import com.fgcine.core.capabilities.probe.ProbeJournal

class FgCineApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Um erro fora dos testes ainda fecha o app, mas fica registrado para o próximo relatório.
        val journal = ProbeJournal(filesDir)
        val crashes = CrashLog(filesDir)
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { journal.crashFile.writeText("${thread.name}: ${error.stackTraceToString()}") }
            crashes.record(thread.name, error, version)
            previous?.uncaughtException(thread, error)
        }
    }
}
