package com.example.data

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Local atomic cache for account folder sizes so the Accounts screen never runs `du` on load.
 * Sizes refresh lazily in the background.
 */
class SizeCacheStore(private val context: Context) {

    private val file: File
        get() = File(context.noBackupFilesDir, "size_cache.json")

    fun loadAll(): Map<String, Long> {
        val f = file
        if (!f.exists()) return emptyMap()
        return runCatching {
            val obj = JSONObject(f.readText())
            val out = mutableMapOf<String, Long>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optLong(k, -1L)
                if (v >= 0L) out[k] = v
            }
            out
        }.getOrDefault(emptyMap())
    }

    fun saveAll(sizes: Map<String, Long>) {
        val dir = context.noBackupFilesDir
        if (!dir.exists()) dir.mkdirs()
        val obj = JSONObject()
        sizes.forEach { (k, v) -> if (v >= 0L) obj.put(k, v) }
        val tmp = File(dir, "size_cache.json.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(obj.toString().toByteArray(Charsets.UTF_8))
            fos.fd.sync()
        }
        tmp.renameTo(file)
    }

    companion object {
        fun key(packageName: String, slotId: String): String = "$packageName::$slotId"

        fun formatBytes(bytes: Long): String {
            if (bytes < 0L) return ""
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(java.util.Locale.US, "%.0f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(java.util.Locale.US, "%.1f MB", mb)
            val gb = mb / 1024.0
            return String.format(java.util.Locale.US, "%.2f GB", gb)
        }
    }
}
