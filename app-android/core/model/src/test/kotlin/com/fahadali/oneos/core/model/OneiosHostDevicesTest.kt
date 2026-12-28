package com.fahadali.oneos.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The device list fetched from the OneiOS repo's committed `devices.json` (docs/oneios.md, "The device list is
 * de-centralized into the OneiOS repo"): the resolution order (the fresh fetch, the last-good cache, the staged
 * runtime's copy, the built-in profiles), the manifest gate (an unparseable source falls through, never hides a good
 * one) and the files-dir cache with its timestamp. The network fetch itself ([OneiosHostDevices.fetch]) is not unit
 * tested: it needs a network, and on the phone it is the same few-seconds GET the runtime and APK checks do.
 */
class OneiosHostDevicesTest {
    @Test
    fun trialProfilesRequireArm64IdentityAndNeverReplaceARejectedOrListedDevice() {
        fun offer(model: String, device: String, soc: String, abis: List<String> = listOf("arm64-v8a"), rows: Set<HostDeviceRow>? = null) =
            OneiosSystem.select(Profiles.resolve(model, device, soc), rows, model, device, SocProps(model = soc), abis).offer
        assertEquals(OneiosSystem.Offer.AUTOMATIC, offer("SM-A576B", "a57x", "s5e8865"))
        assertEquals(OneiosSystem.Offer.AUTOMATIC, offer("Other", "other", "SM8650"))
        assertEquals(OneiosSystem.Offer.LISTED, offer("SM-S928B", "e3q", "SM8650"))
        assertEquals(OneiosSystem.Offer.LISTED, offer("SM-S731B", "r13s", "s5e9945"))
        assertEquals(OneiosSystem.Offer.LISTED, offer("SM-S731U1", "r13s", "s5e9945"))
        val s25FeRows = setOf(HostDeviceRow("galaxy-s25-fe", listOf("SM-S731"), listOf("s5e9945"), takeover = false, tested = false))
        assertEquals("galaxy-s25-fe", OneiosSystem.hostDeviceFor(s25FeRows, "SM-S731B", "s5e9945", "r13s")?.name)
        assertEquals("galaxy-s25-fe", OneiosSystem.hostDeviceFor(s25FeRows, "SM-S731U", "s5e9945", "r13s")?.name)
        // Documented A56 model spoof (SM-S731B on a56x/s5e8855) and other Exynos 2400 codenames must never match S25 FE.
        assertNull(OneiosSystem.hostDeviceFor(s25FeRows, "SM-S731B", "s5e8855", "a56x"))
        assertNull(OneiosSystem.hostDeviceFor(s25FeRows, "SM-S731B", "s5e9945", "r12s"))
        assertEquals(OneiosSystem.Offer.UNAVAILABLE, offer("SM-S928B", "e3q", "wrong"))
        assertEquals(OneiosSystem.Offer.UNAVAILABLE, offer("SM-A356E", "a35x", "s5e8835"))
        assertEquals(OneiosSystem.Offer.UNAVAILABLE, offer("Other", "unknown", "SM8650"))
        assertEquals(OneiosSystem.Offer.UNAVAILABLE, offer("Other", "other", "SM8650", listOf("x86_64")))
        val rows = setOf(HostDeviceRow("example", listOf("Other"), listOf("SM8650")))
        assertEquals(OneiosSystem.Offer.LISTED, offer("Other", "other", "SM8650", rows = rows))
        assertEquals(OneiosSystem.Offer.UNAVAILABLE, offer("Other", "other", "different", rows = rows))
        assertEquals(Level.WARN, OneiosSystem.gate(null, true).level)
        assertFalse(OneiosSystem.takeoverTestedOn(null))
        for (engine in OneiosEngine.entries) {
            assertEquals(listOf("42", "1", "takeover", "ikernel-metal"), OneiosSystem.switchArgs(42, false, engine, true))
        }
    }

    @get:Rule
    val tmp = TemporaryFolder()

    private val nativeManifest = """
        {"devices":[
            {"name":"galaxy-s22","models":[],"exact_models":["SCG13"],"devices":["SCG13"],"socs":["SM8450"],
             "platforms":["taro"],"requires_metal":true,"images":["24C69","24B156"]},
            {"name":"redmagic-11-pro-plus","models":[],"exact_models":["NX809J"],"devices":["NX809J"],"socs":["SM8850"],
             "platforms":["canoe"],"soc_manufacturer":"QTI","requires_metal":true,"images":["24C69","24B156"]}
        ]}
    """.trimIndent()

    private fun select(
        model: String, props: SocProps, device: String = model, json: String? = nativeManifest,
        abis: List<String> = listOf("arm64-v8a"),
    ) = OneiosSystem.select(
        Profiles.resolve(model, device, props.model), json?.let(OneiosSystem::hostDevicesOf), model, device, props, abis,
    )

    @Test
    fun namedMetalPhonesRequireTheReportedHardwareAndKeepTheLaunchHandshake() {
        val rows = OneiosSystem.hostDevicesOf(nativeManifest)!!
        for ((model, props) in listOf("SCG13" to SocProps("QTI", "SM8450", "taro"), "NX809J" to SocProps("QTI", "SM8850", "canoe"))) {
            val selection = select(model, props)
            assertFalse(OneiosSystem.offeredOnHost(rows, model, props.model, model))
            assertTrue(OneiosSystem.offeredOn(null, rows, model, props.model, model, props.platform, props.manufacturer))
            assertEquals(OneiosSystem.Offer.LISTED, selection.offer)
            assertEquals(if (model == "SCG13") "galaxy-s22" else "redmagic-11-pro-plus", selection.host?.name)
            assertTrue(selection.requiresMetal)
            assertEquals(listOf("ikernel-metal"), selection.statusArgs)
            for (engine in OneiosEngine.entries) {
                assertEquals(listOf("42", "1", "takeover", "ikernel-metal"), selection.switchArgs(42, false, engine))
            }
            assertEquals(selection.host, select(model.lowercase(), props.copy(platform = props.platform.uppercase())).host)
            assertNull(select(model + "X", props, device = model).host)
            assertEquals(OneiosSystem.Offer.UNAVAILABLE, select(model, props, device = "other").offer)
            assertEquals(OneiosSystem.Offer.UNAVAILABLE, select(model, props.copy(model = "wrong")).offer)
            assertEquals(OneiosSystem.Offer.UNAVAILABLE, select(model, props.copy(platform = "")).offer)
            assertEquals(OneiosSystem.Offer.UNAVAILABLE, select(model, props.copy(platform = "wrong")).offer)
            assertEquals(OneiosSystem.Offer.UNAVAILABLE, select(model, props, abis = listOf("x86_64")).offer)
            if (model == "NX809J") {
                assertEquals(OneiosSystem.Offer.UNAVAILABLE, select(model, props.copy(manufacturer = "other")).offer)
            }
            val offline = select(model, props, json = null)
            assertEquals(OneiosSystem.Offer.AUTOMATIC, offline.offer)
            assertTrue(offline.requiresMetal)
            assertEquals(listOf("24C69", "24B156"), selection.imageChoices.map { it.build })
            assertEquals(selection.imageChoices, offline.imageChoices)
            assertNull(selection.imageFor("24A446"))
            assertEquals("24C69", selection.imageFor(null)?.build)
            assertEquals("24B156", selection.imageFor("24B156")?.build)
        }
    }

    @Test
    fun imagePickerAndResumeIntersectTheManifestWithNativePreparationSupport() {
        val props = SocProps("QTI", "SM8850", "canoe")
        val stale = nativeManifest.replace("24C69", "24A446")
        val selection = select("NX809J", props, json = stale)
        assertEquals(listOf("24B156"), selection.imageChoices.map { it.build })
        assertNull(selection.imageFor("24A446"))
        assertNull(selection.imageFor("24C69"))
        assertEquals("24B156", selection.imageFor(null)?.build)
        val unavailable = select("NX809J", props, json = stale.replace("24B156", "24A446"))
        assertTrue(unavailable.imageChoices.isEmpty())
        assertNull(unavailable.imageFor(null))
        val old = """{"devices":[{"name":"redmagic-11-pro-plus","models":["NX809J"],"socs":["SM8850"]}]}"""
        assertEquals(OneiosSystem.Offer.AUTOMATIC, select("NX809J", props, json = old).offer)
        val s24 = select("SM-S928B", SocProps("QTI", "SM8650", "pineapple"), device = "e3q")
        assertFalse(s24.requiresMetal)
        assertTrue(s24.statusArgs.isEmpty())
        assertEquals("24A446", s24.imageFor("24A446")?.build)
        assertEquals(listOf("42", "1"), s24.switchArgs(42, false, OneiosEngine.XNU))
    }

    private val manifest = """
        {"devices":[
          {"name":"galaxy-s24-ultra","models":["SM-S928"],"socs":["SM8650"],"takeover":true},
          {"name":"galaxy-s23","models":["SM-S911"],"socs":["SM8550"],"takeover":false}
        ]}
    """.trimIndent()

    private val other = """{"devices":[{"name":"galaxy-s25","models":["SM-S931"],"socs":["SM8750"],"takeover":false}]}"""

    @Test
    fun theFreshFetchWinsOverTheCacheAndTheStagedCopy() {
        val r = OneiosHostDevices.resolve(manifest, other, other)
        assertEquals(OneiosHostDevices.Source.FETCHED, r.source)
        assertTrue(OneiosSystem.offeredOnHost(r.devices!!, "SM-S928B", "SM8650"))
        assertFalse(OneiosSystem.offeredOnHost(r.devices!!, "SM-S931B", "SM8750"))
    }

    @Test
    fun aFetchWithNoAnswerFallsToTheCacheThenTheStagedCopy() {
        assertEquals(OneiosHostDevices.Source.CACHED, OneiosHostDevices.resolve(null, other, manifest).source)
        assertEquals(OneiosHostDevices.Source.STAGED, OneiosHostDevices.resolve(null, null, manifest).source)
        // A blank answer (an empty body) is no answer either: the cache still stands.
        assertEquals(OneiosHostDevices.Source.CACHED, OneiosHostDevices.resolve(" ", other, manifest).source)
        assertEquals(OneiosHostDevices.Source.STAGED, OneiosHostDevices.resolve(null, " ", manifest).source)
    }

    @Test
    fun anUnparseableSourceFallsToTheNextOne() {
        assertEquals(OneiosHostDevices.Source.CACHED, OneiosHostDevices.resolve("not json", other, manifest).source)
        // A manifest without rows is no answer either (it would silently un-offer every phone).
        assertEquals(OneiosHostDevices.Source.STAGED, OneiosHostDevices.resolve("not json", """{"devices": "x"}""", manifest).source)
        assertEquals(OneiosHostDevices.Source.STAGED, OneiosHostDevices.resolve("""{"devices": []}""", null, manifest).source)
    }

    @Test
    fun nothingAnsweredIsTheBuiltInProfiles() {
        val r = OneiosHostDevices.resolve(null, null, null)
        assertEquals(OneiosHostDevices.Source.BUILT_IN, r.source)
        assertNull(r.devices)
        assertFalse(r.fromHostTable)
        // With no list the built-in offer stands alone, exactly as before: the S23 is on it, an unknown phone is not.
        assertTrue(OneiosSystem.offeredOn(Profiles.resolve("SM-S911B", "dm1q", "SM8550").profile, r.devices, "SM-S911B", "SM8550"))
        assertFalse(OneiosSystem.offeredOn(null, r.devices, "SM-S941B", "SM8850"))
    }

    @Test
    fun aHostRowOffersAPhoneTheBuiltInProfilesDoNotKnow() {
        // An SM-S941 (an S26 model no built-in profile matches) on a matching host row: offered, and warned by the
        // gate as an unknown phone (OneiosTest's gate cases) — this is the de-centralized list's whole point.
        val r = OneiosHostDevices.resolve(
            """{"devices":[{"name":"galaxy-s26","models":["SM-S941","SM-S942"],"socs":["SM8850"],"takeover":false}]}""",
            null, null,
        )
        assertTrue(OneiosSystem.offeredOn(null, r.devices, "SM-S941B", "SM8850"))
        assertFalse(OneiosSystem.offeredOn(null, null, "SM-S941B", "SM8850"))
        // The SoC has to match too: an S941 on the Exynos SoC is not the galaxy-s26 row.
        assertFalse(OneiosSystem.offeredOn(null, r.devices, "SM-S941B", "s5e9965"))
    }

    @Test
    fun theCacheRoundTripsWithItsTimestamp() {
        val dir = tmp.root
        assertNull(OneiosHostDevices.loadCache(dir))
        OneiosHostDevices.saveCache(dir, manifest, 1_700_000_000_000)
        assertEquals(manifest to 1_700_000_000_000L, OneiosHostDevices.loadCache(dir))
        // A refresh overwrites both files, and the copy stays the exact text that was saved.
        OneiosHostDevices.saveCache(dir, other, 1_700_000_100_000)
        assertEquals(other to 1_700_000_100_000L, OneiosHostDevices.loadCache(dir))
    }

    @Test
    fun theStagedCopyIsSeparateFromTheCacheAndClearable() {
        val dir = tmp.root
        OneiosHostDevices.saveCache(dir, manifest, 1L)
        OneiosHostDevices.saveStaged(dir, other, 2L)
        assertEquals(other to 2L, OneiosHostDevices.loadStaged(dir))
        assertEquals(manifest to 1L, OneiosHostDevices.loadCache(dir))
        OneiosHostDevices.clearStaged(dir)
        assertNull(OneiosHostDevices.loadStaged(dir))
        assertEquals(manifest to 1L, OneiosHostDevices.loadCache(dir))
    }

    @Test
    fun aBrokenCacheFileIsNoSource() {
        val dir = tmp.root
        OneiosHostDevices.saveCache(dir, manifest, 1L)
        java.io.File(dir, OneiosHostDevices.CACHE_NAME).writeText("   ")
        assertNull(OneiosHostDevices.loadCache(dir))
        java.io.File(dir, OneiosHostDevices.CACHE_NAME).writeText(manifest)
        java.io.File(dir, OneiosHostDevices.CACHE_AGE_NAME).writeText("not a time")
        assertNull(OneiosHostDevices.loadCache(dir))
    }
}
