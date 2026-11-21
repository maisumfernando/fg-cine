package com.fgcine.core.storage

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.fgStore by preferencesDataStore(name = "fgcine")

/** Preferências do app (DataStore, seção 4.1). */
class SettingsStore(private val context: Context) {
    private val videoSettingsKey = stringPreferencesKey("video_settings")
    private val clipCounterKey = intPreferencesKey("clip_counter")
    private val rollKey = intPreferencesKey("roll")

    suspend fun readVideoSettings(): String? = context.fgStore.data.first()[videoSettingsKey]

    suspend fun writeVideoSettings(json: String) {
        context.fgStore.edit { it[videoSettingsKey] = json }
    }

    /** Próximo número de clipe. O rolo avança ao passar de 999. */
    suspend fun nextClip(): Pair<Int, Int> {
        var result = 1 to 1
        context.fgStore.edit { prefs ->
            val roll = prefs[rollKey] ?: 1
            val clip = (prefs[clipCounterKey] ?: 0) + 1
            if (clip > MAX_CLIPS_PER_ROLL) {
                prefs[rollKey] = roll + 1
                prefs[clipCounterKey] = 1
                result = roll + 1 to 1
            } else {
                prefs[rollKey] = roll
                prefs[clipCounterKey] = clip
                result = roll to clip
            }
        }
        return result
    }

    private companion object {
        const val MAX_CLIPS_PER_ROLL = 999
    }
}
