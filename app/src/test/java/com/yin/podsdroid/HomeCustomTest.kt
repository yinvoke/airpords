package com.yin.podsdroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCustomTest {

    @Test fun encodeAndDecodeHiddenHomeItemsRoundTrip() {
        val hidden = setOf(HomeItem.FIND, HomeItem.POPUP)
        val encoded = Prefs.encodeHiddenHome(hidden)
        assertEquals("popup,find", encoded)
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
        val custom = listOf(HomeItem.BATTERY_HEALTH, HomeItem.USAGE, HomeItem.POPUP, HomeItem.FIND)
        val encoded = Prefs.encodeHomeOrder(custom)
        assertEquals("battery_health,usage,popup,find", encoded)
        assertEquals(custom, Prefs.decodeHomeOrder(encoded))

        assertEquals(HomeItem.entries, Prefs.decodeHomeOrder(null))
        assertEquals(
            listOf(HomeItem.USAGE, HomeItem.POPUP, HomeItem.FIND, HomeItem.BATTERY_HEALTH),
            Prefs.decodeHomeOrder("usage,support,unknown,usage"),
        )
    }

    @Test fun settingsHomeCustomDefaultsAndFlags() {
        val def = Settings()
        assertTrue(def.isHomeCustomDefault)
        HomeItem.entries.forEach { assertTrue(def.showOnHome(it)) }

        val hidden = Settings(hiddenHomeItems = setOf(HomeItem.FIND))
        assertFalse(hidden.isHomeCustomDefault)
        assertFalse(hidden.showOnHome(HomeItem.FIND))
        assertTrue(hidden.showOnHome(HomeItem.USAGE))

        val reordered = Settings(homeOrder = HomeItem.entries.reversed())
        assertFalse(reordered.isHomeCustomDefault)
    }
}
