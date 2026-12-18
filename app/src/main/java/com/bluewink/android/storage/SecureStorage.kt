package com.bluewink.android.storage

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import com.bluewink.android.model.ActiveDriveSession
import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.CachedSession
import com.bluewink.android.model.ChargeAlertState
import com.bluewink.android.model.ClimateSettings
import com.bluewink.android.model.CloudSyncConfig
import com.bluewink.android.model.MaintenanceItem
import com.bluewink.android.model.ParkedSpot
import com.bluewink.android.model.ParkingSettings
import com.bluewink.android.model.TripRecord
import com.bluewink.android.model.TwelveVoltSample
import com.bluewink.android.model.WatchdogSettings
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

class AndroidEncryptedStore private constructor(context: Context) : KeyValueStore {
    private val prefs: SharedPreferences = createEncryptedPrefsWithRecovery(context.applicationContext)

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    private companion object {
        const val PREFS_FILE = "bluewink_secure_prefs"

        @Volatile
        private var instance: AndroidEncryptedStore? = null

        fun getOrCreate(context: Context): AndroidEncryptedStore {
            return instance ?: synchronized(this) {
                instance ?: AndroidEncryptedStore(context.applicationContext).also { instance = it }
            }
        }

        fun createEncryptedPrefsWithRecovery(context: Context): SharedPreferences {
            return try {
                createEncryptedPrefs(context)
            } catch (e: GeneralSecurityException) {
                recreateEncryptedPrefs(context)
            } catch (e: IOException) {
                recreateEncryptedPrefs(context)
            }
        }

        private fun recreateEncryptedPrefs(context: Context): SharedPreferences {
            // Recover from Android Keystore / Tink keyset corruption after OS updates without downgrading to plaintext
            runCatching { context.deleteSharedPreferences(PREFS_FILE) }
            runCatching {
                val ks = KeyStore.getInstance("AndroidKeyStore")
                ks.load(null)
                if (ks.containsAlias(MasterKey.DEFAULT_MASTER_KEY_ALIAS)) {
                    ks.deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
                }
            }
            return createEncryptedPrefs(context)
        }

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

    internal object Factory {
        fun shared(context: Context): AndroidEncryptedStore = getOrCreate(context)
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

    fun loadActiveParkedSpot(): ParkedSpot? = decode(KEY_ACTIVE_PARKED_SPOT)
    fun saveActiveParkedSpot(spot: ParkedSpot) = encode(KEY_ACTIVE_PARKED_SPOT, spot)
    fun clearActiveParkedSpot() = store.remove(KEY_ACTIVE_PARKED_SPOT)

    fun loadParkingHistory(): List<ParkedSpot> = decode<List<ParkedSpot>>(KEY_PARKING_HISTORY).orEmpty()
    fun saveParkingHistory(history: List<ParkedSpot>) = encode(KEY_PARKING_HISTORY, history)
    @Synchronized
    fun appendParkingHistory(spot: ParkedSpot, maxEntries: Int = 15): List<ParkedSpot> {
        val updated = (listOf(spot) + loadParkingHistory().filterNot { it.id == spot.id }).take(maxEntries)
        saveParkingHistory(updated)
        return updated
    }
    fun clearParkingHistory() = store.remove(KEY_PARKING_HISTORY)

    fun loadParkingSettings(): ParkingSettings = decode(KEY_PARKING_SETTINGS) ?: ParkingSettings()
    fun saveParkingSettings(settings: ParkingSettings) = encode(KEY_PARKING_SETTINGS, settings)

    fun loadWatchdogSettings(): WatchdogSettings = decode(KEY_WATCHDOG_SETTINGS) ?: WatchdogSettings()
    fun saveWatchdogSettings(settings: WatchdogSettings) = encode(KEY_WATCHDOG_SETTINGS, settings)

    fun loadTwelveVoltHistory(): List<TwelveVoltSample> = decode<List<TwelveVoltSample>>(KEY_TWELVE_VOLT_HISTORY).orEmpty()
    fun saveTwelveVoltHistory(samples: List<TwelveVoltSample>) = encode(KEY_TWELVE_VOLT_HISTORY, samples.takeLast(120))
    @Synchronized
    fun appendTwelveVoltSample(sample: TwelveVoltSample, maxEntries: Int = 60): List<TwelveVoltSample> {
        if (sample.percent !in 1..100) return loadTwelveVoltHistory()
        val current = loadTwelveVoltHistory()
        val last = current.lastOrNull()
        // Deduplicate rapid identical readings within 10 minutes
        if (last != null && last.percent == sample.percent && (sample.timestampMs - last.timestampMs) < 10 * 60_000L) {
            return current
        }
        val updated = (current + sample).takeLast(maxEntries)
        encode(KEY_TWELVE_VOLT_HISTORY, updated)
        return updated
    }

    fun loadActiveDriveSession(): ActiveDriveSession? = decode(KEY_ACTIVE_DRIVE)
    fun saveActiveDriveSession(session: ActiveDriveSession) = encode(KEY_ACTIVE_DRIVE, session)
    fun clearActiveDriveSession() = store.remove(KEY_ACTIVE_DRIVE)

    fun loadTripHistory(): List<TripRecord> = decode<List<TripRecord>>(KEY_TRIP_HISTORY).orEmpty()
    fun saveTripHistory(trips: List<TripRecord>) = encode(KEY_TRIP_HISTORY, trips)
    @Synchronized
    fun upsertTripRecord(trip: TripRecord, maxEntries: Int = 50): List<TripRecord> {
        val updated = (listOf(trip) + loadTripHistory().filterNot { it.id == trip.id }).take(maxEntries)
        saveTripHistory(updated)
        return updated
    }
    fun clearTripHistory() = store.remove(KEY_TRIP_HISTORY)

    fun loadMaintenanceItems(): List<MaintenanceItem> {
        val saved = decode<List<MaintenanceItem>>(KEY_MAINTENANCE_ITEMS)
        if (!saved.isNullOrEmpty()) return saved
        return defaultIoniq5MaintenanceItems()
    }
    fun saveMaintenanceItems(items: List<MaintenanceItem>) = encode(KEY_MAINTENANCE_ITEMS, items)

    fun loadChargeAlertState(): ChargeAlertState = decode(KEY_CHARGE_ALERT_STATE) ?: ChargeAlertState()
    fun saveChargeAlertState(state: ChargeAlertState) = encode(KEY_CHARGE_ALERT_STATE, state)

    fun loadCloudSyncConfig(): CloudSyncConfig = decode(KEY_CLOUD_SYNC_CONFIG) ?: CloudSyncConfig()
    fun saveCloudSyncConfig(config: CloudSyncConfig) = encode(KEY_CLOUD_SYNC_CONFIG, config)
    fun loadCloudSyncPassphrase(): String? = store.getString(KEY_CLOUD_SYNC_PASSPHRASE)
    fun saveCloudSyncPassphrase(passphrase: String) = store.putString(KEY_CLOUD_SYNC_PASSPHRASE, passphrase)
    fun clearCloudSync() {
        store.remove(KEY_CLOUD_SYNC_CONFIG)
        store.remove(KEY_CLOUD_SYNC_PASSPHRASE)
    }

    fun clearAll() {
        clearSession()
        clearConfig()
        clearClimateSettings()
        clearActiveParkedSpot()
        clearParkingHistory()
        clearActiveDriveSession()
        clearTripHistory()
        clearCloudSync()
        store.remove(KEY_PARKING_SETTINGS)
        store.remove(KEY_WATCHDOG_SETTINGS)
        store.remove(KEY_TWELVE_VOLT_HISTORY)
        store.remove(KEY_MAINTENANCE_ITEMS)
        store.remove(KEY_CHARGE_ALERT_STATE)
    }

    private inline fun <reified T> decode(key: String): T? {
        val raw = store.getString(key) ?: return null
        return runCatching { json.decodeFromString<T>(raw) }.getOrNull()
    }

    private inline fun <reified T> encode(key: String, value: T) {
        store.putString(key, json.encodeToString(value))
    }

    companion object {
        @Volatile
        private var sharedInstance: BluewinkStorage? = null

        fun getInstance(context: Context): BluewinkStorage {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: BluewinkStorage(AndroidEncryptedStore.Factory.shared(context)).also {
                    sharedInstance = it
                }
            }
        }

        const val KEY_CONFIG = "bluewink_config"
        const val KEY_SESSION = "bluewink_session"
        const val KEY_CLIMATE = "bluewink_climate"
        const val KEY_ACTIVE_PARKED_SPOT = "bluewink_active_parked_spot"
        const val KEY_PARKING_HISTORY = "bluewink_parking_history"
        const val KEY_PARKING_SETTINGS = "bluewink_parking_settings"
        const val KEY_WATCHDOG_SETTINGS = "bluewink_watchdog_settings"
        const val KEY_TWELVE_VOLT_HISTORY = "bluewink_12v_history"
        const val KEY_ACTIVE_DRIVE = "bluewink_active_drive"
        const val KEY_TRIP_HISTORY = "bluewink_trip_history"
        const val KEY_MAINTENANCE_ITEMS = "bluewink_maintenance_items"
        const val KEY_CHARGE_ALERT_STATE = "bluewink_charge_alert_state"
        const val KEY_CLOUD_SYNC_CONFIG = "bluewink_cloud_sync_config"
        const val KEY_CLOUD_SYNC_PASSPHRASE = "bluewink_cloud_sync_passphrase"

        fun defaultIoniq5MaintenanceItems(): List<MaintenanceItem> = listOf(
            MaintenanceItem(
                id = "tire_rotation",
                title = "Tire Rotation",
                intervalMiles = 7_500,
                notes = "Recommended every 7,500 mi on IONIQ 5 for even EV tire wear",
            ),
            MaintenanceItem(
                id = "cabin_air_filter",
                title = "Cabin Air Filter",
                intervalMiles = 15_000,
                notes = "Easy DIY swap behind the glovebox every 15,000 mi",
            ),
            MaintenanceItem(
                id = "wiper_blades",
                title = "Wiper Blades & Alignment Check",
                intervalMiles = 15_000,
                notes = "Inspect blades, tread depth, and suspension alignment",
            ),
            MaintenanceItem(
                id = "ev_coolant",
                title = "Low-Conductivity EV Coolant",
                intervalMiles = 35_000,
                notes = "Hyundai E-GMP battery coolant flush interval (35k–40k mi)",
            ),
            MaintenanceItem(
                id = "brake_fluid",
                title = "Brake Fluid Flush",
                intervalMiles = 48_000,
                notes = "Inspect & replace brake fluid every 48,000 mi / 4 years",
            ),
        )
    }
}
