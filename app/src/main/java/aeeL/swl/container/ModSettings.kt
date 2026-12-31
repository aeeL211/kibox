package aeeL.swl.container

/** Switches shown on the launcher Settings screen. Keys match `mod_settings.txt`. */
enum class ModToggle(val key: String, val default: Boolean) {
    FREE_IAP("free_iap", true),
    INFINITY_PACK("infinity_pack", true),
    NO_ADS("no_ads", true),
    UNLOCK_SKINS("unlock_skins", false),
    UNLOCK_ACHIEVEMENTS("unlock_achievements", false),
    HOLD_SPELL_BUY("hold_spell_buy", false),
    CONTROL_ALL_UNITS("control_all_units", false),
}

/** Numeric choices shown on the launcher Settings screen. Keys match `mod_settings.txt`. */
enum class ModNumber(
    val key: String,
    val default: Int,
    val minimum: Int,
    val maximum: Int,
    val step: Int,
) {
    CONTROL_ALL_MODE("control_all_mode", 0, 0, 1, 1);

    /** Clamps to the bounds and snaps to the nearest step above [minimum]. */
    fun clamp(value: Int): Int {
        val bounded = value.coerceIn(minimum, maximum)
        val steps = (bounded - minimum + step / 2) / step
        return (minimum + steps * step).coerceAtMost(maximum)
    }

    /** Parses a written value, rejecting malformed, off-grid, and out-of-range values. */
    fun parse(text: String): Int? {
        val digits = if (text.startsWith('-')) text.substring(1) else text
        if (digits.isEmpty() || digits.any { it !in '0'..'9' }) return null
        val value = text.toIntOrNull() ?: return null
        if (value < minimum || value > maximum) return null
        if (step > 0 && (value - minimum) % step != 0) return null
        return value
    }
}

/** Immutable snapshot of every mod setting, written atomically for the game process. */
data class ModSettings(
    val enabled: Set<ModToggle> = DEFAULT_ENABLED,
    val numbers: Map<ModNumber, Int> = DEFAULT_NUMBERS,
) {

    operator fun get(toggle: ModToggle): Boolean = toggle in enabled

    operator fun get(number: ModNumber): Int = numbers[number] ?: number.default

    fun with(toggle: ModToggle, enabled: Boolean): ModSettings = copy(
        enabled = if (enabled) this.enabled + toggle else this.enabled - toggle
    )

    fun with(number: ModNumber, value: Int): ModSettings =
        copy(numbers = numbers + (number to number.clamp(value)))

    fun encode(): String = buildString {
        for (toggle in ModToggle.entries) {
            append(toggle.key).append('=').append(if (toggle in enabled) 1 else 0).append('\n')
        }
        for (number in ModNumber.entries) {
            append(number.key).append('=').append(this@ModSettings[number]).append('\n')
        }
    }

    companion object {
        val DEFAULT_ENABLED: Set<ModToggle> = setOf(
            ModToggle.FREE_IAP,
            ModToggle.INFINITY_PACK,
            ModToggle.NO_ADS,
        )
        val DEFAULT_NUMBERS: Map<ModNumber, Int> =
            ModNumber.entries.associateWith { it.default }

        /** Missing, unknown, or malformed lines fall back to that key's default. */
        fun decode(text: String): ModSettings {
            val values = ModToggle.entries.associateWith { it.default }.toMutableMap()
            val numbers = DEFAULT_NUMBERS.toMutableMap()
            for (line in text.lineSequence()) {
                val separator = line.indexOf('=')
                if (separator <= 0) continue
                val key = line.substring(0, separator).trim()
                val raw = line.substring(separator + 1).trim()
                val toggle = ModToggle.entries.firstOrNull { it.key == key }
                if (toggle != null) {
                    when (raw) {
                        "1" -> values[toggle] = true
                        "0" -> values[toggle] = false
                    }
                    continue
                }
                val number = ModNumber.entries.firstOrNull { it.key == key } ?: continue
                number.parse(raw)?.let { numbers[number] = it }
            }
            return ModSettings(
                enabled = values.filterValues { it }.keys.toSet(),
                numbers = numbers,
            )
        }
    }
}
