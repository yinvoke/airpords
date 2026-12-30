package com.yin.podsdroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCustomTest {

    @Test fun decodeThemeModeDefaultsToSystem() {
        assertEquals(ThemeMode.SYSTEM, Prefs.decodeThemeMode(null))
        assertEquals(ThemeMode.SYSTEM, Prefs.decodeThemeMode("invalid"))
        assertEquals(ThemeMode.LIGHT, Prefs.decodeThemeMode("light"))
        assertEquals(ThemeMode.DARK, Prefs.decodeThemeMode("dark"))
        assertEquals(ThemeMode.SYSTEM, Prefs.decodeThemeMode("system"))
    }

    @Test fun decodeHomeLayoutSupportsNewAndLegacyValues() {
        assertEquals(HomeLayout.MIXED, Prefs.decodeHomeLayout(null, legacyList = false))
        assertEquals(HomeLayout.LIST, Prefs.decodeHomeLayout(null, legacyList = true))
        assertEquals(HomeLayout.CARDS, Prefs.decodeHomeLayout("cards", legacyList = true))
        assertEquals(HomeLayout.MIXED, Prefs.decodeHomeLayout("mixed", legacyList = true))
        assertEquals(HomeLayout.LIST, Prefs.decodeHomeLayout("list", legacyList = false))
        assertEquals(HomeLayout.MIXED, Prefs.decodeHomeLayout("invalid", legacyList = false))
    }

    @Test fun encodeAndDecodeHiddenHomeItemsRoundTrip() {
        val hidden = setOf(HomeItem.FIND, HomeItem.WIDGETS, HomeItem.POPUP)
        val encoded = Prefs.encodeHiddenHome(hidden)
        assertEquals("popup,widgets,find", encoded)
        assertEquals(hidden, Prefs.decodeHiddenHome(encoded))
    }

    @Test fun decodeHiddenIgnoresBlankAndUnknownKeys() {
        assertEquals(emptySet<HomeItem>(), Prefs.decodeHiddenHome(null))
        assertEquals(emptySet<HomeItem>(), Prefs.decodeHiddenHome(""))
        assertEquals(
            setOf(HomeItem.USAGE, HomeItem.BATTERY_HEALTH),
            Prefs.decodeHiddenHome("usage,support,unknown_item,,battery_health"),
        )
    }

    @Test fun encodeAndDecodeHomeOrderFillsMissingAndDeduplicates() {
        val custom = listOf(HomeItem.BATTERY_HEALTH, HomeItem.WIDGETS, HomeItem.USAGE, HomeItem.POPUP, HomeItem.FIND)
        val encoded = Prefs.encodeHomeOrder(custom)
        assertEquals("battery_health,widgets,usage,popup,find", encoded)
        assertEquals(custom, Prefs.decodeHomeOrder(encoded))

        assertEquals(HomeItem.entries, Prefs.decodeHomeOrder(null))
        assertEquals(
            listOf(HomeItem.USAGE, HomeItem.POPUP, HomeItem.WIDGETS, HomeItem.FIND, HomeItem.BATTERY_HEALTH),
            Prefs.decodeHomeOrder("usage,support,unknown,usage"),
        )
    }

    @Test fun settingsHomeCustomDefaultsAndFlags() {
        val def = Settings()
        assertTrue(def.isHomeCustomDefault)
        HomeItem.entries.forEach { assertTrue(def.showOnHome(it)) }

        assertFalse(Settings(homeLayout = HomeLayout.CARDS).isHomeCustomDefault)

        val hidden = Settings(hiddenHomeItems = setOf(HomeItem.WIDGETS))
        assertFalse(hidden.isHomeCustomDefault)
        assertFalse(hidden.showOnHome(HomeItem.WIDGETS))
        assertTrue(hidden.showOnHome(HomeItem.USAGE))

        val reordered = Settings(homeOrder = HomeItem.entries.reversed())
        assertFalse(reordered.isHomeCustomDefault)
    }
}
