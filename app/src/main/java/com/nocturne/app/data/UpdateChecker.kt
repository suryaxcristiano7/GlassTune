package com.nocturne.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Pastebin version control: checked on every app launch. */
object UpdateChecker {
    const val PASTE_URL = "https://pastebin.com/raw/4PXVR0sW"
    const val RELEASES_URL =
        "https://github.com/suryaxcristiano7/GlassTune/releases"

    data class UpdateInfo(
        val version: String,
        val necessary: Boolean,
        val logs: String
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private fun parseVersion(v: String): List<Int> =
        v.trim().removePrefix("v").split(".")
            .map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }

    fun isNewer(latest: String, current: String): Boolean {
        val a = parseVersion(latest)
        val b = parseVersion(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Returns update info when a newer version exists, else null. */
    suspend fun check(currentVersion: String): UpdateInfo? =
        withContext(Dispatchers.IO) {
            try {
                val body = client.newCall(
                    Request.Builder().url(PASTE_URL).build()
                ).execute().use { it.body?.string() } ?: return@withContext null
                val json = JSONObject(body.trim())
                val version = json.optString("version")
                val available = json.optBoolean("update_available", false)
                if (!available || version.isBlank()) return@withContext null
                if (!isNewer(version, currentVersion)) return@withContext null
                UpdateInfo(
                    version = version,
                    necessary = json.optBoolean("update_necessary", false),
                    logs = json.optString("update_logs")
                )
            } catch (e: Exception) {
                null
            }
        }
}
