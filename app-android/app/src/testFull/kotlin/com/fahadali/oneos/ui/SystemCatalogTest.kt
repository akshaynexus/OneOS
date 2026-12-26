package com.fahadali.oneos.ui

import com.fahadali.oneos.core.model.Images
import com.fahadali.oneos.core.model.OneiosSystem.Offer
import com.fahadali.oneos.core.model.SystemFamily
import com.fahadali.oneos.core.root.RootScript.Verb
import com.fahadali.oneos.session.AndroidRomPolicy
import com.fahadali.oneos.session.OneosLegacyData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemCatalogTest {
    private fun defaults(offer: Offer = Offer.LISTED, macos: Boolean = true) =
        SystemCatalog.cards(offer, macos) { error("Android ROM catalogue was evaluated without opt-in") }

    @Test fun disabledByDefaultAndRespectsDeviceSupport() {
        assertFalse(AndroidRomPolicy.DEFAULT)
        assertEquals(listOf(Platform.IOS, Platform.MACOS), defaults().map { it.platform })
        assertEquals(listOf(Platform.IOS), defaults(Offer.AUTOMATIC, macos = false).map { it.platform })
        assertEquals(listOf(Platform.IOS), defaults(macos = false).map { it.platform })
        val empty = defaults(Offer.UNAVAILABLE)
        assertTrue(empty.isEmpty())
        assertNull(SystemCatalog.selected(empty, "IOS"))
    }

    @Test fun migratedAndStaleChoicesFallBackToIosWithoutLosingAMacSelection() {
        val cards = defaults()
        val legacy = """<map><string name="last_card_family">PIXEL</string></map>""".toByteArray()
        val imported = OneosLegacyData.parse("oneos_navigation", legacy)["last_card_family"] as String
        assertEquals(0, SystemCatalog.selected(cards, imported))
        for (family in SystemFamily.entries) assertEquals(0, SystemCatalog.selected(cards, family.name))
        assertEquals(0, SystemCatalog.selected(cards, null))
        assertEquals(0, SystemCatalog.selected(cards, "retired"))
        assertEquals(1, SystemCatalog.selected(cards, Platform.MACOS.name))
        assertEquals(0, SystemCatalog.selected(defaults(macos = false), Platform.MACOS.name))
    }

    @Test fun optInAddsRomsAndOptOutIgnoresTheirSelection() {
        val image = Images.FIND_N6
        val rom = CatalogEntry(image.name, image, 0, true)
        val cards = SystemCatalog.cards(Offer.LISTED, macosSupported = true, androidRoms = true) { listOf(rom) }
        assertEquals(defaults() + rom, cards)
        assertEquals(2, SystemCatalog.selected(cards, image.family.name))
        assertEquals(0, SystemCatalog.selected(defaults(), image.family.name))
        assertEquals(listOf(rom), SystemCatalog.cards(Offer.UNAVAILABLE, true, true) { listOf(rom) })
    }

    @Test fun optOutBlocksGuestCommandsAndKeepsRecoveryAndAppUpdates() {
        assertEquals(listOf(Verb.RECOVER, Verb.SELFUPDATE), Verb.entries.filter { AndroidRomPolicy.allows(it, false) })
        assertTrue(Verb.entries.all { AndroidRomPolicy.allows(it, true) })
    }
}
