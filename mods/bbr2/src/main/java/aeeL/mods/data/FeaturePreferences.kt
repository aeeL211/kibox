package aeeL.mods.data

import aeeL.mods.domain.FeatureIds
import aeeL.mods.natives.change
import android.content.Context
import android.content.SharedPreferences

/**
 * Feature values and their on-disk form. Feature numbers are the storage keys;
 * the settings stored here are the ones the native hooks read on each call.
 */
class FeaturePreferences private constructor(context: Context?) {
    init {
        val host = requireNotNull(context) { "FeaturePreferences needs an application context" }
        store = requireNotNull(host.applicationContext).getSharedPreferences(
            host.packageName + PREFERENCES_SUFFIX,
            Context.MODE_PRIVATE
        )
    }

    fun readInt(key: Int): Int {
        try {
            return store.getInt(key.toString(), DEFAULT_INT_VALUE)
        } catch (ex: ClassCastException) {
            return 0
        }
    }

    fun readInt(key: String, defaultValue: Int): Int = store.getInt(key, defaultValue)

    fun writeInt(key: Int, value: Int) {
        store.edit().putInt(key.toString(), value).apply()
    }

    fun removeInt(key: Int) {
        store.edit().remove(key.toString()).apply()
    }

    fun writeInt(key: String, value: Int) {
        store.edit().putInt(key, value).apply()
    }

    fun readLong(key: String): Long = store.getLong(key, DEFAULT_LONG_VALUE)

    fun writeLong(key: String, value: Long) {
        store.edit().putLong(key, value).apply()
    }

    fun readString(key: Int): String? {
        try {
            return store.getString(key.toString(), DEFAULT_STRING_VALUE)
        } catch (ex: ClassCastException) {
            return ""
        }
    }

    fun writeString(key: Int, value: String?) {
        store.edit().putString(key.toString(), value).apply()
    }

    fun readBoolean(key: Int, defaultValue: Boolean): Boolean {
        try {
            return store.getBoolean(key.toString(), defaultValue)
        } catch (ex: ClassCastException) {
            return defaultValue
        }
    }

    fun readBoolean(key: String, defaultValue: Boolean): Boolean =
        store.getBoolean(key, defaultValue)

    fun writeBoolean(key: Int, value: Boolean) {
        store.edit().putBoolean(key.toString(), value).apply()
    }

    fun writeBoolean(key: String, value: Boolean) {
        store.edit().putBoolean(key, value).apply()
    }

    fun contains(key: String): Boolean = store.contains(key)

    /**
     * Removes every saved feature value. Display settings, icon source, menu
     * position, and section state have keys that do not parse as a feature
     * number, so they stay.
     */
    fun clearFeatures() {
        val editor = store.edit()
        for (key in store.all.keys) {
            if (isFeatureKey(key)) {
                editor.remove(key)
            }
        }
        editor.apply()
    }

    companion object {
        private const val PREFERENCES_SUFFIX = "_preferences"
        private const val DEFAULT_STRING_VALUE = ""
        private const val DEFAULT_INT_VALUE = 0
        private const val DEFAULT_LONG_VALUE = 0L
        private const val DEFAULT_BOOLEAN_VALUE = false

        private lateinit var store: SharedPreferences

        @Volatile
        private var instance: FeaturePreferences? = null

        // Written from the menu thread and read by the native callbacks.
        @Volatile
        private var saveEnabled = false

        /** Application context used by the static feature helpers. */
        @JvmField
        var appContext: Context? = null

        @JvmStatic
        fun with(context: Context?): FeaturePreferences {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: FeaturePreferences(context).also { instance = it }
            }
        }

        /** True when the Simpan preferensi switch is on. */
        @JvmStatic
        fun isSaveEnabled(): Boolean = saveEnabled

        @JvmStatic
        fun saveInt(featureNumber: Int, value: Int) {
            if (saveEnabled || featureNumber < 0) {
                with(appContext).writeInt(featureNumber, value)
                if (value > 0 && featureNumber == FeatureIds.SET_XP) {
                    with(appContext).removeInt(FeatureIds.SET_LEVEL)
                } else if (value > 0 && featureNumber == FeatureIds.SET_LEVEL) {
                    with(appContext).removeInt(FeatureIds.SET_XP)
                }
            }
            change(featureNumber, value, false)
        }

        @JvmStatic
        fun saveLong(featureNumber: Int, longValue: Long) {
            if (saveEnabled || featureNumber < 0) {
                with(appContext).writeLong(featureNumber.toString(), longValue)
            }
            change(featureNumber, 0, false)
        }

        @JvmStatic
        fun saveString(featureNumber: Int, text: String?) {
            if (saveEnabled || featureNumber < 0) {
                with(appContext).writeString(featureNumber, text)
            }
            change(featureNumber, 0, false)
        }

        @JvmStatic
        fun saveBoolean(featureNumber: Int, enabled: Boolean) {
            // The switch itself is always stored, and it also drives the session
            // value so the next change is gated without a rebuild.
            if (featureNumber == -1) {
                saveEnabled = enabled
            }
            if (saveEnabled || featureNumber < 0) {
                with(appContext).writeBoolean(featureNumber, enabled)
            }
            change(featureNumber, 0, enabled)
        }

        @JvmStatic
        fun loadInt(featureNumber: Int): Int {
            if (saveEnabled || featureNumber < 0) {
                val value = with(appContext).readInt(featureNumber)
                change(featureNumber, value, false)
                return value
            }
            if (featureNumber >= 0) {
                change(featureNumber, 0, false)
            }
            return 0
        }

        @JvmStatic
        fun loadLong(featureNumber: Int): Long {
            if (saveEnabled || featureNumber < 0) {
                val longValue = with(appContext).readLong(featureNumber.toString())
                change(featureNumber, 0, false)
                return longValue
            }
            if (featureNumber >= 0) {
                change(featureNumber, 0, false)
            }
            return 0L
        }

        @JvmStatic
        fun loadBoolean(featureNumber: Int, defaultValue: Boolean): Boolean {
            val value = with(appContext).readBoolean(featureNumber, defaultValue)
            if (featureNumber == -1) {
                saveEnabled = value
            }
            var stored = defaultValue
            if (saveEnabled || featureNumber < 0) {
                stored = value
            }

            change(featureNumber, 0, stored)
            return stored
        }

        @JvmStatic
        fun loadString(featureNumber: Int): String? {
            if (saveEnabled || featureNumber < 0) {
                val text = with(appContext).readString(featureNumber)
                change(featureNumber, 0, false)
                return text
            }
            if (featureNumber >= 0) {
                change(featureNumber, 0, false)
            }
            return ""
        }

        /** Clears native feature state back to the row defaults without persisting. */
        @JvmStatic
        fun resetNative() {
            for (id in intArrayOf(
                FeatureIds.UNLOCK_DRIVERS,
                FeatureIds.UNLOCK_CARS,
                FeatureIds.UNLOCK_DRIVER_SKINS,
                FeatureIds.UNLOCK_CAR_SKINS,
                FeatureIds.FREE_IAP,
                FeatureIds.SET_COINS,
                FeatureIds.SET_GEMS,
                FeatureIds.SET_DECALS,
                FeatureIds.SET_XP,
                FeatureIds.SET_LEVEL,
                FeatureIds.SET_POWERUP,
                FeatureIds.MAX_LEVEL_POWERUP,
                FeatureIds.RICHEST_CHEST
            )) {
                change(id, 0, false)
            }
            change(FeatureIds.DISABLE_ADS, 0, true)
        }

        /** True when this feature has a stored value. Display settings persist even
         * when saving feature values is off. */
        @JvmStatic
        fun isSaved(featureNumber: Int): Boolean {
            if (!saveEnabled && featureNumber >= 0) {
                return false
            }
            return with(appContext).contains(featureNumber.toString())
        }

        private fun isFeatureKey(key: String): Boolean {
            if (key.isEmpty()) {
                return false
            }
            for (i in key.indices) {
                if (!key[i].isDigit()) {
                    return false
                }
            }
            return true
        }
    }
}
