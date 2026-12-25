package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.apkManagerDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "apk_manager_settings"
)

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val LANGUAGE = stringPreferencesKey("language")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val ACCENT_COLOR = stringPreferencesKey("accent_color")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val CUSTOM_FOLDER_URI = stringPreferencesKey("custom_folder_uri")
        val CUSTOM_FOLDER_NAME = stringPreferencesKey("custom_folder_name")
        val FILE_NAME_TOKENS = stringPreferencesKey("file_name_tokens")
    }

    val preferencesFlow: Flow<UserPreferences> = context.apkManagerDataStore.data.map { prefs ->
        val rawTokens = prefs[Keys.FILE_NAME_TOKENS]
        val parsedTokens = rawTokens
            ?.split(",")
            ?.mapNotNull { FileNameToken.fromKey(it.trim()) }
            ?.distinct()
            ?.takeIf { it.isNotEmpty() }
            ?: FileNameToken.DEFAULT_LIST

        UserPreferences(
            language = LanguageOption.fromTag(prefs[Keys.LANGUAGE]),
            themeMode = ThemeMode.fromKey(prefs[Keys.THEME_MODE]),
            accentColor = AccentColor.fromKey(prefs[Keys.ACCENT_COLOR]),
            useDynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: false,
            customFolderUri = prefs[Keys.CUSTOM_FOLDER_URI],
            customFolderName = prefs[Keys.CUSTOM_FOLDER_NAME],
            fileNameTokens = parsedTokens,
        )
    }

    suspend fun setLanguage(language: LanguageOption) {
        context.apkManagerDataStore.edit { it[Keys.LANGUAGE] = language.tag }
    }

    suspend fun setThemeMode(themeMode: ThemeMode) {
        context.apkManagerDataStore.edit { it[Keys.THEME_MODE] = themeMode.key }
    }

    suspend fun setAccentColor(accentColor: AccentColor) {
        context.apkManagerDataStore.edit { it[Keys.ACCENT_COLOR] = accentColor.key }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.apkManagerDataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setCustomFolder(uriString: String?, displayName: String?) {
        context.apkManagerDataStore.edit { prefs ->
            if (uriString.isNullOrBlank()) {
                prefs.remove(Keys.CUSTOM_FOLDER_URI)
                prefs.remove(Keys.CUSTOM_FOLDER_NAME)
            } else {
                prefs[Keys.CUSTOM_FOLDER_URI] = uriString
                prefs[Keys.CUSTOM_FOLDER_NAME] = displayName ?: uriString
            }
        }
    }

    suspend fun toggleFileNameToken(token: FileNameToken) {
        context.apkManagerDataStore.edit { prefs ->
            val current = prefs[Keys.FILE_NAME_TOKENS]
                ?.split(",")
                ?.mapNotNull { FileNameToken.fromKey(it.trim()) }
                ?.distinct()
                ?.takeIf { it.isNotEmpty() }
                ?: FileNameToken.DEFAULT_LIST

            val updated = if (token in current) {
                if (current.size > 1) current - token else current
            } else {
                FileNameToken.entries.filter { it == token || it in current }
            }
            prefs[Keys.FILE_NAME_TOKENS] = updated.joinToString(",") { it.key }
        }
    }
}
