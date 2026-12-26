package com.fahadali.oneos.core.root

import com.fahadali.oneos.core.model.OneiosEngine
import com.fahadali.oneos.core.root.OneiosUsage.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OneiosUsageTest {
    private val usage = OneiosUsage.parse(
        listOf(
            "storage-item image 10",
            "storage-item hosted-data 4",
            "storage-item ikernel 20",
            "storage-item other 5",
            "storage-item newer 1",
            "storage-item old-ios 7",
            "storage-item downloads 0",
            "storage-item x -3",
            "storage-free 100",
        ),
    )!!

    @Test
    fun readsPartsAndCountsUnknownOnesAsIos() {
        assertEquals(47 * 1024L, usage.total)
        assertEquals(100 * 1024L, usage.freeBytes)
        assertNull(OneiosUsage.parse(listOf("storage-item image 10")))
    }

    private val hosted = OneiosStatus(staged = true, engine = OneiosEngine.XNU, nativeOldCopy = true)
    private val native = hosted.copy(
        engine = OneiosEngine.IKERNEL, nativeBuild = "24C69", ready = true,
        ikernelAvailable = true, ikernelGpuHostAvailable = true,
        image = OneiosStatus.Image("1", "27.2.1", "24B156", 100),
        runtime = OneiosStatus.Runtime("1", "1", "bin/xnuhost", "1"),
    )

    @Test
    fun theOldCopyIsOfferedOnlyOnceItWasReplaced() {
        assertEquals(listOf(Part.OLD_IOS to 7 * 1024L, Part.IKERNEL to 20 * 1024L), usage.cleanable(hosted, OneiosEngine.XNU))
        assertEquals(
            listOf(Part.IMAGE to 10 * 1024L, Part.OTHER to 6 * 1024L, Part.HOSTED_DATA to 4 * 1024L),
            usage.inUse(hosted, OneiosEngine.XNU),
        )
        val pending = hosted.copy(nativeOldCopy = false)
        assertEquals(listOf(Part.IKERNEL to 20 * 1024L), usage.cleanable(pending, OneiosEngine.XNU))
        assertTrue(Part.OLD_IOS to 7 * 1024L in usage.inUse(pending, OneiosEngine.XNU))
    }

    @Test
    fun bothConfiguredAndSelectedEnginesAreProtected() {
        assertEquals(listOf(Part.OLD_IOS to 7 * 1024L, Part.HOSTED_DATA to 4 * 1024L), usage.cleanable(native, OneiosEngine.IKERNEL))
        val all = usage.copy(parts = usage.parts + mapOf(Part.GUNYAH to 123L, Part.MACOS to 456L))
        val mac = native.copy(guestOs = "macos", gunyahFiles = true)
        assertEquals(
            listOf(Part.OLD_IOS, Part.HOSTED_DATA),
            all.cleanable(mac, OneiosEngine.GUNYAH).map { it.first },
        )
        assertTrue(all.cleanable(native.copy(sessionOpen = true), OneiosEngine.IKERNEL).isEmpty())
        assertTrue(all.cleanable(native.copy(checking = true), OneiosEngine.IKERNEL).isEmpty())
        assertTrue(all.cleanable(OneiosStatus(), OneiosEngine.IKERNEL).isEmpty())
    }

    @Test
    fun onlyAnExplicitReviewOfAReadyNativeInstallationAllowsHostedImageRemoval() {
        val token = "a".repeat(64)
        val reviewed = usage.copy(hostedImageKey = token)
        val selected = OneiosUsage.Selection(reviewed, native, OneiosEngine.IKERNEL, setOf(Part.IMAGE))
        assertEquals(10 * 1024L, selected.bytes)
        assertTrue(selected.validFor(native, OneiosEngine.IKERNEL))
        assertEquals(listOf("hosted-image-$token"), selected.cleanArgs())
        assertTrue(OneiosRoot.problems(OneiosRoot.Verb.STORAGE, listOf("clean") + selected.cleanArgs()).isEmpty())
        for (changed in listOf(
            hosted, native.copy(image = null), native.copy(nativeBuild = "unprepared"), native.copy(nativeBuild = "runtime"),
            native.copy(nativeBuild = "24B156"), native.copy(sessionOpen = true), native.copy(ready = false),
            native.copy(guestOs = "macos"), native.copy(ikernelAvailable = false), native.copy(ikernelGpuHostAvailable = false),
            native.copy(runtime = null), native.copy(image = native.image!!.copy(build = "24C69")),
        )) assertTrue(!selected.validFor(changed, OneiosEngine.IKERNEL))
        assertTrue(!selected.validFor(native, OneiosEngine.GUNYAH))
        assertTrue(!selected.copy(usage = usage).validFor(native, OneiosEngine.IKERNEL))
        assertTrue(!selected.copy(parts = setOf(Part.IMAGE, Part.IKERNEL)).validFor(native, OneiosEngine.IKERNEL))
        assertTrue(OneiosStorage.supported(native, OneiosEngine.IKERNEL))
        assertTrue(!OneiosStorage.supported(native, OneiosEngine.GUNYAH))
        assertTrue(!OneiosStorage.supported(native.copy(guestOs = "macos"), OneiosEngine.IKERNEL))
    }

    @Test
    fun onlyOldFilesPassTheVerb() {
        assertEquals(
            emptyList<String>(),
            OneiosRoot.problems(OneiosRoot.Verb.STORAGE, listOf("clean", "downloads", "old-builds", "kernel-backup", "ikernel", "hosted-data", "remove-macos")),
        )
        for (bad in listOf(emptyList(), listOf("clean"), listOf("clean", "image"), listOf("clean", "hosted-image-abc"),
            listOf("clean", "runtime"), listOf("clean", "gunyah"), listOf("show", "x"), listOf("drop"))) {
            assertTrue(bad.toString(), OneiosRoot.problems(OneiosRoot.Verb.STORAGE, bad).isNotEmpty())
        }
        assertNull(OneiosUsage.parse(listOf("storage-item image 10", "storage-hosted 1", "storage-free 2")))
        assertNull(OneiosUsage.parse(listOf("storage-free 100")))
        assertNull(OneiosUsage.parse(listOf("storage-item image 9007199254740991", "storage-item runtime 2", "storage-free 1")))
    }
}
