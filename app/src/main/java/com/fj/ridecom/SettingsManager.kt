package com.fj.ridecom

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsManager(private val context: Context) {

    companion object {
        val THEME_MODE = stringPreferencesKey("theme_mode") // "light", "dark", "system"
        val MUSIC_VOLUME = floatPreferencesKey("music_volume")
        val MIC_SENSITIVITY = intPreferencesKey("mic_sensitivity")
        val DUCKED_VOLUME_FACTOR = floatPreferencesKey("ducked_volume_factor")
        val DUCKING_ENABLED = booleanPreferencesKey("ducking_enabled")
        val SOUND_FEEDBACK_ENABLED = booleanPreferencesKey("sound_feedback_enabled")
    }

    val themeModeFlow: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[THEME_MODE] ?: "dark"
    }

    val musicVolumeFlow: Flow<Float> = context.dataStore.data.map { preferences ->
        preferences[MUSIC_VOLUME] ?: 0.60f
    }

    val micSensitivityFlow: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[MIC_SENSITIVITY] ?: 15
    }

    val duckedVolumeFactorFlow: Flow<Float> = context.dataStore.data.map { preferences ->
        preferences[DUCKED_VOLUME_FACTOR] ?: 0.05f
    }

    val duckingEnabledFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[DUCKING_ENABLED] ?: true
    }

    val soundFeedbackEnabledFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[SOUND_FEEDBACK_ENABLED] ?: true
    }

    suspend fun saveThemeMode(mode: String) {
        context.dataStore.edit { it[THEME_MODE] = mode }
    }

    suspend fun saveMusicVolume(volume: Float) {
        context.dataStore.edit { it[MUSIC_VOLUME] = volume }
    }

    suspend fun saveMicSensitivity(sensitivity: Int) {
        context.dataStore.edit { it[MIC_SENSITIVITY] = sensitivity }
    }

    suspend fun saveDuckedVolumeFactor(factor: Float) {
        context.dataStore.edit { it[DUCKED_VOLUME_FACTOR] = factor }
    }

    suspend fun saveDuckingEnabled(enabled: Boolean) {
        context.dataStore.edit { it[DUCKING_ENABLED] = enabled }
    }

    suspend fun saveSoundFeedbackEnabled(enabled: Boolean) {
        context.dataStore.edit { it[SOUND_FEEDBACK_ENABLED] = enabled }
    }
}
