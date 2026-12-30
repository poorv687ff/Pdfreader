package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.AppSettings
import com.example.data.model.ReadingType
import com.example.data.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "flipshelf_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val DIM_LIGHT = intPreferencesKey("dim_light_level")
        val EYE_CARE = intPreferencesKey("eye_care_level")
        val READING_TYPE = stringPreferencesKey("reading_type")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val SOUND_ENABLED = booleanPreferencesKey("sound_enabled")
        val READER_LANDSCAPE = booleanPreferencesKey("reader_landscape")
        val HAS_SEEDED_SAMPLES = booleanPreferencesKey("has_seeded_samples_v2")
        val DEFAULT_DARK_APPLIED = booleanPreferencesKey("default_dark_applied_v1")
        val REMOVED_STARTER_PDFS = booleanPreferencesKey("removed_starter_pdfs_v1")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            dimLightLevel = (prefs[Keys.DIM_LIGHT] ?: 0).coerceIn(-5, 5),
            eyeCareLevel = (prefs[Keys.EYE_CARE] ?: 0).coerceIn(0, 5),
            readingType = runCatching {
                ReadingType.valueOf(prefs[Keys.READING_TYPE] ?: ReadingType.BOOK.name)
            }.getOrDefault(ReadingType.BOOK),
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.DARK.name)
            }.getOrDefault(ThemeMode.DARK),
            isSoundEnabled = prefs[Keys.SOUND_ENABLED] ?: true,
            isReaderLandscape = prefs[Keys.READER_LANDSCAPE] ?: false
        )
    }

    suspend fun getSettingsOnce(): AppSettings = settingsFlow.first()

    suspend fun setDimLightLevel(level: Int) {
        context.dataStore.edit { it[Keys.DIM_LIGHT] = level.coerceIn(-5, 5) }
    }

    suspend fun setEyeCareLevel(level: Int) {
        context.dataStore.edit { it[Keys.EYE_CARE] = level.coerceIn(0, 5) }
    }

    suspend fun setReadingType(type: ReadingType) {
        context.dataStore.edit { it[Keys.READING_TYPE] = type.name }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setSoundEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SOUND_ENABLED] = enabled }
    }

    suspend fun setReaderLandscape(landscape: Boolean) {
        context.dataStore.edit { it[Keys.READER_LANDSCAPE] = landscape }
    }

    suspend fun ensureDefaultDarkOnce() {
        val prefs = context.dataStore.data.first()
        if (prefs[Keys.DEFAULT_DARK_APPLIED] != true) {
            context.dataStore.edit {
                it[Keys.THEME_MODE] = ThemeMode.DARK.name
                it[Keys.DEFAULT_DARK_APPLIED] = true
            }
        }
    }

    suspend fun hasRemovedStarterPdfs(): Boolean =
        context.dataStore.data.first()[Keys.REMOVED_STARTER_PDFS] ?: false

    suspend fun markStarterPdfsRemoved() {
        context.dataStore.edit { it[Keys.REMOVED_STARTER_PDFS] = true }
    }

    suspend fun hasSeededSamples(): Boolean =
        context.dataStore.data.first()[Keys.HAS_SEEDED_SAMPLES] ?: false

    suspend fun markSamplesSeeded() {
        context.dataStore.edit { it[Keys.HAS_SEEDED_SAMPLES] = true }
    }

    suspend fun applyAll(settings: AppSettings) {
        context.dataStore.edit {
            it[Keys.DIM_LIGHT] = settings.dimLightLevel.coerceIn(-5, 5)
            it[Keys.EYE_CARE] = settings.eyeCareLevel.coerceIn(0, 5)
            it[Keys.READING_TYPE] = settings.readingType.name
            it[Keys.THEME_MODE] = settings.themeMode.name
            it[Keys.SOUND_ENABLED] = settings.isSoundEnabled
            it[Keys.READER_LANDSCAPE] = settings.isReaderLandscape
        }
    }
}
