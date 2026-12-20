package com.nocturne.app

import android.app.Application
import com.nocturne.app.data.Extractor
import com.nocturne.app.data.Library
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

class NocturneApp : Application() {
    override fun onCreate() {
        super.onCreate()
        installCrashLogger()
        Extractor.init()
        Library.init(this)
    }

    /** Any future crash writes filesDir/crash.log instead of silently closing. */
    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                File(filesDir, "crash.log").writeText(
                    "GlassTune crash on ${thread.name}\n$sw"
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
