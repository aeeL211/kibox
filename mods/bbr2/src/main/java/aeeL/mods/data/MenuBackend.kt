package aeeL.mods.data

import aeeL.mods.domain.FeatureCatalog
import aeeL.mods.domain.FeatureEntry
import aeeL.mods.domain.FeatureIds
import aeeL.mods.domain.FeaturePage
import aeeL.mods.domain.MenuGateway
import aeeL.mods.domain.Player
import aeeL.mods.domain.PlayerListParser
import aeeL.mods.domain.PlayerPosition
import aeeL.mods.domain.RoomController
import aeeL.mods.util.Log
import android.content.Context

/**
 * Backend of the menu window. The UI builds views and asks this class for
 * every value and action; no view reads a native list or a preference itself.
 */
class MenuBackend(context: Context) {

    private val appContext: Context = context.applicationContext ?: context
    private val preferences: FeaturePreferences
    private val gateway: MenuGateway = NativeMenuGateway()

    // Native returns the same String instance while the room list is unchanged,
    // so the parse only runs when the game thread stored a different list.
    private var playerText: String? = null
    private var playerRows: List<Player> = emptyList()

    /** Room selection, follow, and aura state. */
    val room = RoomController(gateway)

    init {
        FeaturePreferences.appContext = appContext
        preferences = FeaturePreferences.with(appContext)
    }

    fun isSaveEnabled(): Boolean = FeaturePreferences.isSaveEnabled()

    fun isGameLibraryLoaded(): Boolean = gateway.isGameLibraryLoaded()

    fun featurePages(): List<FeaturePage> = FeatureCatalog.pages(gateway.loadFeatureList())

    fun settingsEntries(): List<FeatureEntry> = FeatureCatalog.settings(gateway.loadSettingsList())

    fun iconData(): String? = gateway.loadIcon()

    fun iconSource(): String? = gateway.loadIconSource()

    fun players(): List<Player> {
        val text = gateway.loadPlayerList()
        if (text === playerText) {
            return playerRows
        }
        playerText = text
        playerRows = PlayerListParser.parse(text)
        return playerRows
    }

    fun position(): PlayerPosition? = PlayerPosition.parse(gateway.loadPlayerPosition())

    fun toggleValue(entry: FeatureEntry.Toggle): Boolean =
        FeaturePreferences.loadBoolean(entry.number, entry.on)

    fun saveToggle(entry: FeatureEntry.Toggle, enabled: Boolean) {
        FeaturePreferences.saveBoolean(entry.number, enabled)
        if (entry.number == FeatureIds.SAVE_PREFERENCES && !enabled) {
            preferences.clearFeatures()
        }
    }

    fun sliderValue(entry: FeatureEntry.Slider): Int {
        val defaultValue = if (entry.number == FeatureIds.ICON_OPACITY) {
            FeatureIds.DEFAULT_ICON_OPACITY
        } else {
            entry.default
        }
        // 0 is a valid value for gravity, so the default is only used when this
        // feature was never saved.
        val saved = FeaturePreferences.isSaved(entry.number)
        var value = if (saved) {
            FeaturePreferences.loadInt(entry.number)
        } else {
            defaultValue
        }
        if (value < entry.min) {
            value = entry.min
        }
        if (value > entry.max) {
            value = entry.max
        }
        if (!saved) {
            FeaturePreferences.saveInt(entry.number, value)
        }
        return value
    }

    fun saveSlider(entry: FeatureEntry.Slider, value: Int) {
        FeaturePreferences.saveInt(entry.number, value)
    }

    fun onOffValue(entry: FeatureEntry.OnOffButton): Boolean =
        FeaturePreferences.loadBoolean(entry.number, entry.on)

    fun saveOnOff(entry: FeatureEntry.OnOffButton, enabled: Boolean) {
        FeaturePreferences.saveBoolean(entry.number, enabled)
    }

    fun spinnerValue(entry: FeatureEntry.Spinner): Int =
        FeaturePreferences.loadInt(entry.number)

    fun saveSpinner(entry: FeatureEntry.Spinner, index: Int) {
        FeaturePreferences.saveInt(entry.number, index)
    }

    fun textValue(entry: FeatureEntry.TextInput): String =
        FeaturePreferences.loadString(entry.number).orEmpty()

    fun saveText(entry: FeatureEntry.TextInput, text: String) {
        FeaturePreferences.saveString(entry.number, text)
    }

    fun numberValue(entry: FeatureEntry.NumberInput): Long = if (entry.useLong) {
        FeaturePreferences.loadLong(entry.number)
    } else {
        FeaturePreferences.loadInt(entry.number).toLong()
    }

    fun saveNumber(entry: FeatureEntry.NumberInput, value: Long) {
        if (entry.useLong) {
            FeaturePreferences.saveLong(entry.number, value)
        } else {
            FeaturePreferences.saveInt(entry.number, value.toInt())
        }
    }

    fun checkBoxValue(entry: FeatureEntry.CheckBox): Boolean =
        FeaturePreferences.loadBoolean(entry.number, entry.on)

    fun saveCheckBox(entry: FeatureEntry.CheckBox, checked: Boolean) {
        FeaturePreferences.saveBoolean(entry.number, checked)
    }

    fun radioValue(entry: FeatureEntry.Radio): Int =
        FeaturePreferences.loadInt(entry.number)

    fun saveRadio(entry: FeatureEntry.Radio, choice: Int) {
        FeaturePreferences.saveInt(entry.number, choice)
    }

    /** One-shot action: native reads the value once and the row has no on/off state. */
    fun trigger(entry: FeatureEntry.Button) {
        FeaturePreferences.saveInt(entry.number, 0)
    }

    /** One-shot action whose native flag is a boolean, like the kick and key refresh. */
    fun triggerFlag(entry: FeatureEntry.Button) {
        FeaturePreferences.saveBoolean(entry.number, false)
    }

    fun iconPositionX(default: Int): Int = readInt(KEY_POSITION_X, default)

    fun iconPositionY(default: Int): Int = readInt(KEY_POSITION_Y, default)

    fun saveIconPosition(x: Int, y: Int) {
        try {
            preferences.writeInt(KEY_POSITION_X, x)
            preferences.writeInt(KEY_POSITION_Y, y)
        } catch (t: Throwable) {
            Log.d(TAG, "Icon position could not be saved", t)
        }
    }

    fun isSectionOpen(title: String, fallback: Boolean): Boolean = try {
        preferences.readBoolean(KEY_SECTION_OPEN_PREFIX + title, fallback)
    } catch (t: Throwable) {
        fallback
    }

    fun saveSectionOpen(title: String, open: Boolean) {
        try {
            preferences.writeBoolean(KEY_SECTION_OPEN_PREFIX + title, open)
        } catch (t: Throwable) {
            Log.d(TAG, "Section state could not be saved", t)
        }
    }

    private fun readInt(key: String, fallback: Int): Int = try {
        preferences.readInt(key, fallback)
    } catch (t: Throwable) {
        Log.d(TAG, "Preference could not be read", t)
        fallback
    }

    private companion object {
        const val TAG = "MenuBackend"
        const val KEY_POSITION_X = "ui_posisi_x"
        const val KEY_POSITION_Y = "ui_posisi_y"
        const val KEY_SECTION_OPEN_PREFIX = "ui_lipat_"
    }
}
