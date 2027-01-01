package aeeL.mods.domain

/**
 * Typed form of the row list sent by native. One row of the native list is one
 * entry here, so the UI never parses text.
 *
 * Feature numbers are a contract with the native hooks and with the Java UI.
 * A row that has no native feature (category, section, link) carries -1.
 */
sealed interface FeatureEntry {
    data class Toggle(val number: Int, val name: String, val on: Boolean) : FeatureEntry
    data class Slider(
        val number: Int,
        val name: String,
        val min: Int,
        val max: Int,
        val default: Int,
        val decimals: Int
    ) : FeatureEntry

    data class Button(val number: Int, val name: String) : FeatureEntry
    data class OnOffButton(val number: Int, val name: String, val on: Boolean) : FeatureEntry
    data class Spinner(val number: Int, val name: String, val values: List<String>) : FeatureEntry
    data class TextInput(val number: Int, val name: String) : FeatureEntry
    data class NumberInput(val number: Int, val name: String, val max: Long, val useLong: Boolean) :
        FeatureEntry

    data class CheckBox(val number: Int, val name: String, val on: Boolean) : FeatureEntry
    data class Radio(val number: Int, val name: String, val options: List<String>) : FeatureEntry
    data class Section(val title: String, val open: Boolean) : FeatureEntry
    data class Link(val name: String, val url: String) : FeatureEntry
    data class Category(val title: String) : FeatureEntry
    data class PlayerList(val name: String) : FeatureEntry
    data class Position(val name: String) : FeatureEntry
    data class Text(val text: String, val rich: Boolean) : FeatureEntry
}

/** One page of the menu: a rail tab and the rows under it. */
data class FeaturePage(val title: String, val entries: List<FeatureEntry>)

/** Feature numbers shared by the menu UI, the preferences, and the native list. */
object FeatureIds {
    const val SAVE_PREFERENCES = -1
    const val FORCE_LOAD = -100
    const val ICON_OPACITY = -4
    const val ICON_SIZE = -5
    const val ICON_SOURCE = -6

    const val WORLD_LOCAL = 31
    const val WORLD_BACKGROUND = 32
    const val WORLD_TIME = 33
    const val WORLD_WEATHER = 34

    const val REFRESH_KICK = 36
    const val REFRESH_KEY = 37
    const val FREE_CAM = 38

    const val UNLOCK_DRIVERS = 100
    const val UNLOCK_CARS = 101
    const val UNLOCK_DRIVER_SKINS = 102
    const val UNLOCK_CAR_SKINS = 103
    const val FREE_IAP = 104
    const val SET_COINS = 105
    const val SET_GEMS = 106
    const val SET_DECALS = 107
    const val SET_XP = 108
    const val SET_LEVEL = 109
    const val SET_ITEM_AMOUNT = 110

    /** The default written for the icon opacity slider, in percent. */
    const val DEFAULT_ICON_OPACITY = 100

    val SETTINGS_ICON_IDS = setOf(ICON_OPACITY, ICON_SIZE, ICON_SOURCE)
}

/**
 * Reads the row format of `menu/feature_list.cpp`:
 *
 * `[CollapseAdd_]<number>_<Type>[_True]_<label>[_<values...>]`
 *
 * `_True` marks a row that starts switched on. A missing number means the row
 * has no native feature. Unknown or malformed rows are dropped: one bad row
 * must not take down the menu.
 */
object FeatureCatalog {

    private const val DEFAULT_GROUP = "Umum"
    private const val ICON_GROUP = "Ikon melayang"
    private const val BODY_PREFIX = "CollapseAdd_"
    private const val SWITCHED_ON = "_True"
    private const val UNNUMBERED = -1

    /** Splits the feature list at every Collapse_ / Category_ header. */
    fun pages(raw: Array<String>?): List<FeaturePage> {
        if (raw == null) {
            return emptyList()
        }

        val pages = ArrayList<FeaturePage>()
        var entries = ArrayList<FeatureEntry>()
        var title = DEFAULT_GROUP
        for (line in raw) {
            val header = headerTitle(line)
            if (header == null) {
                parse(line)?.let { entries.add(it) }
                continue
            }
            if (entries.isNotEmpty()) {
                pages.add(FeaturePage(title, entries))
            }
            entries = ArrayList()
            title = header
        }
        if (entries.isNotEmpty()) {
            pages.add(FeaturePage(title, entries))
        }
        return pages
    }

    /** Settings list; display settings are grouped under their own heading when every row is numbered. */
    fun settings(raw: Array<String>?): List<FeatureEntry> {
        if (raw == null) {
            return emptyList()
        }

        val parsed = raw.mapNotNull { parse(it) }
        if (raw.any { leadingNumber(clean(it).substringBefore('_')) == null }) {
            return parsed
        }

        val general = ArrayList<FeatureEntry>()
        val icon = ArrayList<FeatureEntry>()
        for (entry in parsed) {
            val number = numberOf(entry) ?: return parsed
            if (number in FeatureIds.SETTINGS_ICON_IDS) {
                icon.add(entry)
            } else {
                general.add(entry)
            }
        }
        if (general.isEmpty() || icon.isEmpty()) {
            return parsed
        }
        return listOf(FeatureEntry.Category(DEFAULT_GROUP)) + general +
            listOf(FeatureEntry.Category(ICON_GROUP)) + icon
    }

    private fun parse(raw: String): FeatureEntry? {
        var text = clean(raw)
        val on = text != raw
        if (text.startsWith(BODY_PREFIX)) {
            text = text.substring(BODY_PREFIX.length)
        }

        val number = leadingNumber(text.substringBefore('_'))
        if (number != null) {
            text = text.substring(text.indexOf('_') + 1)
        }

        val parts = splitJava(text, "_")
        if (parts.isEmpty()) {
            return null
        }

        return try {
            when (parts[0]) {
                "Toggle" -> FeatureEntry.Toggle(number ?: UNNUMBERED, parts[1], on)

                "SeekBar" -> FeatureEntry.Slider(
                    number ?: UNNUMBERED,
                    parts[1],
                    parts[2].toInt(),
                    parts[3].toInt(),
                    if (parts.size > 4) parts[4].toInt() else parts[2].toInt(),
                    if (parts.size > 5) parts[5].toInt() else 0
                )

                "Button" -> FeatureEntry.Button(number ?: UNNUMBERED, parts[1])

                "ButtonOnOff" -> FeatureEntry.OnOffButton(number ?: UNNUMBERED, parts[1], on)

                "Spinner" -> FeatureEntry.Spinner(
                    number ?: UNNUMBERED,
                    parts[1],
                    splitJava(parts[2], ",")
                )

                "InputText" -> FeatureEntry.TextInput(number ?: UNNUMBERED, parts[1])

                "InputValue" -> numberInput(number, parts, false)

                "InputLValue" -> numberInput(number, parts, true)

                "CheckBox" -> FeatureEntry.CheckBox(number ?: UNNUMBERED, parts[1], on)

                "RadioButton" -> FeatureEntry.Radio(
                    number ?: UNNUMBERED,
                    parts[1],
                    splitJava(parts[2], ",")
                )

                "Collapse" -> FeatureEntry.Section(parts[1], on)

                "ButtonLink" -> FeatureEntry.Link(parts[1], parts[2])

                "Category" -> FeatureEntry.Category(parts[1])

                "PlayerList" -> FeatureEntry.PlayerList(parts[1])

                "LivePos" -> FeatureEntry.Position(parts[1])

                "RichTextView" -> FeatureEntry.Text(parts[1], false)

                "RichWebView" -> FeatureEntry.Text(parts[1], true)

                else -> null
            }
        } catch (error: RuntimeException) {
            null
        }
    }

    private fun numberInput(number: Int?, parts: List<String>, useLong: Boolean): FeatureEntry? =
        when (parts.size) {
            3 -> FeatureEntry.NumberInput(
                number ?: UNNUMBERED,
                parts[2],
                parts[1].toLong(),
                useLong
            )

            2 -> FeatureEntry.NumberInput(
                number ?: UNNUMBERED,
                parts[1],
                0L,
                useLong
            )

            else -> null
        }

    /** Title of a Collapse_ / Category_ header, still HTML-encoded for the UI. */
    private fun headerTitle(raw: String): String? {
        val parts = splitJava(clean(raw), "_")
        if (parts.size < 2 || (parts[0] != "Collapse" && parts[0] != "Category")) {
            return null
        }
        return parts[1]
    }

    /** The switched-on marker is a suffix on any row, so it is removed first. */
    private fun clean(raw: String): String =
        if (raw.contains(SWITCHED_ON)) raw.replaceFirst(SWITCHED_ON, "") else raw

    private fun leadingNumber(part: String): Int? {
        if (part.isEmpty()) {
            return null
        }
        val digits = if (part.startsWith("-")) part.substring(1) else part
        if (digits.isEmpty() || !digits.all { it in '0'..'9' }) {
            return null
        }
        return part.toIntOrNull()
    }

    private fun numberOf(entry: FeatureEntry): Int? = when (entry) {
        is FeatureEntry.Toggle -> entry.number
        is FeatureEntry.Slider -> entry.number
        is FeatureEntry.Button -> entry.number
        is FeatureEntry.OnOffButton -> entry.number
        is FeatureEntry.Spinner -> entry.number
        is FeatureEntry.TextInput -> entry.number
        is FeatureEntry.NumberInput -> entry.number
        is FeatureEntry.CheckBox -> entry.number
        is FeatureEntry.Radio -> entry.number
        is FeatureEntry.Section -> null
        is FeatureEntry.Link -> null
        is FeatureEntry.Category -> null
        is FeatureEntry.PlayerList -> null
        is FeatureEntry.Position -> null
        is FeatureEntry.Text -> null
    }

    /** Java String.split: limit 0 drops trailing empty strings, a negative limit keeps them. */
    private fun splitJava(value: String, delimiter: String, limit: Int = 0): List<String> =
        java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(delimiter))
            .split(value, limit).toList()
}
