package com.bluewink.android.storage

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.CachedSession
import com.bluewink.android.model.ClimateSettings
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

class AndroidEncryptedStore(context: Context) : KeyValueStore {
    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    private companion object {
        const val PREFS_FILE = "bluewink_secure_prefs"

        fun createEncryptedPrefs(context: Context): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                PREFS_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
    }
}

class InMemoryKeyValueStore : KeyValueStore {
    private val map = mutableMapOf<String, String>()
    override fun getString(key: String): String? = map[key]
    override fun putString(key: String, value: String) {
        map[key] = value
    }

    override fun remove(key: String) {
        map.remove(key)
    }
}

class BluewinkStorage(private val store: KeyValueStore) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun loadConfig(): AppConfig? = decode(KEY_CONFIG)
    fun saveConfig(config: AppConfig) = encode(KEY_CONFIG, config)
    fun clearConfig() = store.remove(KEY_CONFIG)

    fun loadSession(): CachedSession? = decode(KEY_SESSION)
    fun saveSession(session: CachedSession) = encode(KEY_SESSION, session)
    fun clearSession() = store.remove(KEY_SESSION)

    fun loadClimateSettings(): ClimateSettings? = decode(KEY_CLIMATE)
    fun saveClimateSettings(settings: ClimateSettings) = encode(KEY_CLIMATE, settings)
    fun clearClimateSettings() = store.remove(KEY_CLIMATE)

    fun clearAll() {
        clearSession()
        clearConfig()
        clearClimateSettings()
    }

    private inline fun <reified T> decode(key: String): T? {
        val raw = store.getString(key) ?: return null
        return runCatching { json.decodeFromString<T>(raw) }.getOrNull()
    }

    private inline fun <reified T> encode(key: String, value: T) {
        store.putString(key, json.encodeToString(value))
    }

    companion object {
        const val KEY_CONFIG = "bluewink_config"
        const val KEY_SESSION = "bluewink_session"
        const val KEY_CLIMATE = "bluewink_climate"
    }
}
