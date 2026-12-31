package aeeL.swl.container

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ModSettingsTest {

    private lateinit var directory: File
    private lateinit var store: ModSettingsStore

    @Before
    fun setUp() {
        directory = File.createTempFile("mods", "test").apply { delete(); mkdirs() }
        store = ModSettingsStore(File(directory, "mod_settings.txt"))
    }

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun defaultsMatchRequestedToggles() {
        val settings = ModSettings()
        assertTrue(settings[ModToggle.FREE_IAP])
        assertTrue(settings[ModToggle.INFINITY_PACK])
        assertTrue(settings[ModToggle.NO_ADS])
        assertFalse(settings[ModToggle.UNLOCK_SKINS])
        assertFalse(settings[ModToggle.UNLOCK_ACHIEVEMENTS])
        assertFalse(settings[ModToggle.HOLD_SPELL_BUY])
        assertFalse(settings[ModToggle.CONTROL_ALL_UNITS])
        assertEquals(0, settings[ModNumber.CONTROL_ALL_MODE])
        assertEquals(settings, ModSettings.decode(""))
    }

    @Test
    fun togglingIsImmutableAndRoundTripsThroughEncoding() {
        val original = ModSettings()
        val changed = original
            .with(ModToggle.FREE_IAP, false)
            .with(ModToggle.UNLOCK_SKINS, true)
            .with(ModToggle.UNLOCK_ACHIEVEMENTS, true)
            .with(ModToggle.HOLD_SPELL_BUY, true)
            .with(ModToggle.CONTROL_ALL_UNITS, true)
            .with(ModNumber.CONTROL_ALL_MODE, 1)
        assertTrue(original[ModToggle.FREE_IAP])
        assertFalse(original[ModToggle.UNLOCK_SKINS])
        assertFalse(original[ModToggle.CONTROL_ALL_UNITS])
        assertEquals(0, original[ModNumber.CONTROL_ALL_MODE])
        assertFalse(changed[ModToggle.FREE_IAP])
        assertTrue(changed[ModToggle.UNLOCK_SKINS])
        assertTrue(changed[ModToggle.UNLOCK_ACHIEVEMENTS])
        assertTrue(changed[ModToggle.NO_ADS])
        assertTrue(changed[ModToggle.HOLD_SPELL_BUY])
        assertTrue(changed[ModToggle.CONTROL_ALL_UNITS])
        assertEquals(1, changed[ModNumber.CONTROL_ALL_MODE])
        assertTrue(changed.encode().endsWith("control_all_mode=1\n"))
        assertEquals(changed, ModSettings.decode(changed.encode()))
    }

    @Test
    fun numericSettingsClampAndRejectInvalidValues() {
        val number = ModNumber.CONTROL_ALL_MODE
        assertEquals(0, number.clamp(-3))
        assertEquals(0, number.clamp(0))
        assertEquals(1, number.clamp(1))
        assertEquals(1, number.clamp(9))
        assertEquals(0, ModNumber.CONTROL_ALL_MODE.parse("0"))
        assertEquals(1, ModNumber.CONTROL_ALL_MODE.parse("1"))
        assertNull(number.parse("-1"))
        assertNull(number.parse("2"))
        assertNull(number.parse("+1"))
        assertNull(number.parse("maybe"))
        assertEquals(1, ModSettings().with(number, 7)[number])
    }

    @Test
    fun corruptLinesFallBackToDefaultsPerSwitch() {
        val decoded = ModSettings.decode(
            "free_iap=0\nno_ads=maybe\nunknown=1\ngarbage\nplay_games_sync=0\n" +
                "control_all_units=maybe\ncontrol_all_mode=2\n"
        )
        assertFalse(decoded[ModToggle.FREE_IAP])
        assertTrue(decoded[ModToggle.NO_ADS])
        assertTrue(decoded[ModToggle.INFINITY_PACK])
        assertFalse(decoded[ModToggle.UNLOCK_SKINS])
        assertFalse(decoded[ModToggle.CONTROL_ALL_UNITS])
        assertEquals(0, decoded[ModNumber.CONTROL_ALL_MODE])
        assertFalse(decoded.encode().contains("play_games_sync"))
    }

    @Test
    fun storeRoundTripsAndDefaultsWhenMissing() {
        assertEquals(ModSettings(), store.read())
        val settings = ModSettings()
            .with(ModToggle.UNLOCK_SKINS, true)
            .with(ModToggle.CONTROL_ALL_UNITS, true)
            .with(ModNumber.CONTROL_ALL_MODE, 1)
        store.write(settings)
        assertEquals(settings, store.read())
        assertEquals(settings, ModSettingsStore(File(directory, "mod_settings.txt")).read())
    }
}
