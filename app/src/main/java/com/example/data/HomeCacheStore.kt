package com.example.data

import android.content.Context
import com.example.domain.AccountSlot
import com.example.domain.ManagedAppRecord
import com.example.domain.SwitchEngineMode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Last known Home list, only for drawing the screen while root checks run.
 * The engine never reads it: every change is still decided from the vault.
 */
class HomeCacheStore(context: Context) {
    private val file = File(context.noBackupFilesDir, "home_cache.json")

    fun load(): List<ManagedAppRecord> = runCatching {
        val apps = JSONArray(file.readText())
        List(apps.length()) { i ->
            val a = apps.getJSONObject(i)
            val active = a.getString("active")
            val slots = a.getJSONArray("slots")
            ManagedAppRecord(
                packageName = a.getString("pkg"),
                label = a.getString("label"),
                versionName = a.optString("version"),
                uid = -1,
                activeSlotId = active,
                slots = List(slots.length()) { j ->
                    val s = slots.getJSONObject(j)
                    AccountSlot(
                        id = s.getString("id"),
                        name = s.getString("name"),
                        colorKey = s.getString("color"),
                        isActive = s.getString("id") == active,
                        cachedSizeBytes = s.optLong("size", -1L)
                    )
                },
                includeExternalByDefault = a.optBoolean("external"),
                switchMode = SwitchEngineMode.valueOf(a.getString("mode"))
            )
        }
    }.getOrDefault(emptyList())

    fun save(records: List<ManagedAppRecord>) {
        runCatching {
            val apps = JSONArray()
            records.forEach { r ->
                val slots = JSONArray()
                r.slots.forEach { s ->
                    slots.put(
                        JSONObject().put("id", s.id).put("name", s.name)
                            .put("color", s.colorKey).put("size", s.cachedSizeBytes)
                    )
                }
                apps.put(
                    JSONObject().put("pkg", r.packageName).put("label", r.label)
                        .put("version", r.versionName).put("active", r.activeSlotId)
                        .put("external", r.includeExternalByDefault)
                        .put("mode", r.switchMode.name).put("slots", slots)
                )
            }
            val tmp = File(file.path + ".tmp")
            tmp.writeText(apps.toString())
            tmp.renameTo(file)
        }
    }
}
