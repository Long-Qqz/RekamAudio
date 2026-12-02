package com.example.rekamaudio.service

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persistent record of what the capture pipeline actually did.
 *
 * Logcat cannot be read on a normal phone, so when a long recording turns out
 * to be empty there is nothing left to inspect. Every meaningful step is
 * mirrored into a plain text file here, and Settings can export it, so the
 * next failure can be diagnosed instead of guessed at.
 */
object DiagnosticsLog {

    private const val TAG = "DiagnosticsLog"
    private const val FILE_NAME = "rekam_diagnostics.log"
    private const val MAX_BYTES = 512L * 1024L
    private const val KEEP_BYTES = 200 * 1024

    private val lock = Any()
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    @Volatile private var logFile: File? = null
    @Volatile private var sessionStartAt = 0L

    fun init(context: Context) {
        if (logFile != null) return
        synchronized(lock) {
            if (logFile != null) return
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            logFile = File(dir, FILE_NAME)
        }
    }

    /** Marks a new recording so every later line can be timed against it. */
    fun startSession() {
        sessionStartAt = System.currentTimeMillis()
    }

    fun log(message: String) {
        val target = logFile ?: return
        val elapsed = if (sessionStartAt == 0L) 0L else System.currentTimeMillis() - sessionStartAt
        val line = "${timeFormat.format(Date())} [${elapsed}ms] $message"
        Log.d(TAG, message)
        synchronized(lock) {
            try {
                trimIfNeeded(target)
                target.appendText(line + "\n")
            } catch (t: Throwable) {
                Log.e(TAG, "Cannot write diagnostics log", t)
            }
        }
    }

    /** Keeps the file bounded without losing the most recent history. */
    private fun trimIfNeeded(target: File) {
        if (!target.exists() || target.length() < MAX_BYTES) return
        val text = target.readText()
        val tail = if (text.length > KEEP_BYTES) text.substring(text.length - KEEP_BYTES) else text
        target.writeText("--- log trimmed ---\n" + tail)
    }

    /** Copies the log into Downloads so it can be shared from a file manager. */
    fun export(context: Context): Uri? {
        val source = logFile ?: return null
        if (!source.exists()) return null
        val name = "rekam_diagnostics_" +
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".txt"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/RekamAudio")
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        return try {
            val uri = context.contentResolver.insert(collection, values) ?: return null
            context.contentResolver.openOutputStream(uri)?.use { out ->
                source.inputStream().use { it.copyTo(out) }
            }
            uri
        } catch (t: Throwable) {
            Log.e(TAG, "Cannot export diagnostics log", t)
            null
        }
    }

    fun hasContent(): Boolean = logFile?.let { it.exists() && it.length() > 0L } ?: false
}
