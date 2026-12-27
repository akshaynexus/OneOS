package com.fahadali.oneos.core.model

import com.fahadali.oneos.core.model.OneiosJailbreak.Option.ENVIRONMENT
import com.fahadali.oneos.core.model.OneiosJailbreak.Option.TWEAKS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OneiosJailbreakTest {
    private val installed = OneiosJailbreak(true, true, false, false, false)
    private val stock = OneiosConf.Show.plain("")

    @Test fun respectsBothMarkersAndNeverRemovesAnExplicitOff() {
        assertFalse(installed.setting(ENVIRONMENT, stock).on)
        assertFalse(installed.setting(TWEAKS, stock).canChange)
        val marked = installed.copy(marker = true, tweaksMarker = true)
        assertTrue(marked.setting(ENVIRONMENT, stock).fromMarker)
        assertTrue(marked.setting(TWEAKS, stock).fromMarker)
        val off = stock.copy(set = mapOf(ENVIRONMENT.key to "0", TWEAKS.key to "off"))
        assertFalse(marked.setting(ENVIRONMENT, off).on)
        assertFalse(marked.setting(TWEAKS, off).on)
        assertFalse(marked.setting(TWEAKS, off).canChange)
        assertEquals("ikernel-jailbreak=0\n", OneiosConf.stdin(listOf(ENVIRONMENT.change(false))))
        assertEquals("ikernel-jailbreak=1\n", OneiosConf.stdin(listOf(ENVIRONMENT.change(true))))
        assertEquals("ikernel-tweaks=0\n", OneiosConf.stdin(listOf(TWEAKS.change(false))))
    }

    @Test fun tweaksFromAMarkerRequireConfirmationOfTheRuntimeGateAndNeverOverrideOff() {
        val marked = installed.copy(marker = true)
        assertEquals(listOf(ENVIRONMENT.change(true)), marked.enable(ENVIRONMENT, stock))
        assertEquals(listOf(ENVIRONMENT.change(true), TWEAKS.change(true)), marked.enable(TWEAKS, stock))
        val explicit = stock.copy(set = mapOf(ENVIRONMENT.key to "1"))
        assertEquals(listOf(TWEAKS.change(true)), marked.enable(TWEAKS, explicit))
        assertTrue(marked.enable(TWEAKS, stock.copy(set = mapOf(ENVIRONMENT.key to "0"))).isEmpty())
        assertTrue(marked.copy(safeMode = true).enable(TWEAKS, explicit).isEmpty())
        assertTrue(marked.copy(bootstrap = false).enable(ENVIRONMENT, explicit).isEmpty())
    }

    @Test fun neverEnablesWithoutBootstrapOrInSafeModeButAlwaysAllowsTurningOff() {
        val missing = installed.copy(bootstrap = false)
        assertFalse(missing.setting(ENVIRONMENT, stock).canChange)
        assertTrue(missing.copy(marker = true).setting(ENVIRONMENT, stock).canChange)
        val enabled = stock.copy(set = mapOf(ENVIRONMENT.key to "1"))
        assertTrue(installed.setting(TWEAKS, enabled).canChange)
        assertFalse(installed.setting(TWEAKS, enabled).on)
        val safe = installed.copy(safeMode = true)
        assertFalse(safe.setting(TWEAKS, enabled).canChange)
        val saved = stock.copy(set = mapOf(ENVIRONMENT.key to "0", TWEAKS.key to "1"))
        assertTrue(safe.setting(TWEAKS, saved).on && safe.setting(TWEAKS, saved).canChange)
        assertNull(OneiosJailbreak.parse("""{"bootstrap":true}"""))
    }

    @Test fun handlesConfigOnlyKeysWithoutGenericTogglesOrResetAll() {
        val catalog = OneiosConf.parseCatalog(
            """{"version":1,"keys":[{"name":"ikernel-jailbreak","kind":"bool"}],
                "switches":[{"name":"ikernel-tweaks","kind":"bool","default":"0"}]}""",
        ).getOrThrow()
        assertTrue(ENVIRONMENT.supported(catalog) && TWEAKS.supported(catalog))
        assertTrue(OneiosConf.groups(catalog, stock).isEmpty())
        assertFalse(ENVIRONMENT.supported(null))
        assertFalse(ENVIRONMENT.supported(catalog.copy(keys = emptyList())))
    }
}
