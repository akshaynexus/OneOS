package com.fahadali.oneos.session

import com.fahadali.oneos.core.model.OneiosHostDevices
import com.fahadali.oneos.core.root.RootShell
import com.fahadali.oneos.session.OneosLegacyData.Companion.GUNYAH
import com.fahadali.oneos.session.OneosLegacyData.Companion.IKERNEL
import com.fahadali.oneos.session.OneosLegacyReader.LEGACY
import com.fahadali.oneos.session.OneosLegacyReader.TARGET
import com.fahadali.oneos.session.OneosMigration.Choice
import com.fahadali.oneos.session.OneosMigration.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class OneosMigrationTest {
    @get:Rule val temporary = TemporaryFolder()

    private val runtime = "runtime 0.1.120 - 12 12345 123456 kernel/xnu.macho build-1 24B156:kernel/24B156/xnu.macho:build-2"
    private val image = "image 27.3 24C69 10 20000 123457 - -"
    private val old = OneosMigration.Source("/data/user/11/$LEGACY", 1110123, 123, 456)
    private val staged = OneiosHostDevices.STAGED_NAME
    private val age = OneiosHostDevices.STAGED_AGE_NAME
    private val manifest = """{"devices":[{"name":"test","models":["TEST"],"socs":["test"],"unknown":"omit"}]}"""

    private fun xml(contents: String) = """<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map>$contents</map>""".toByteArray()
    private fun text(key: String, value: String) = """<string name="$key">$value</string>"""
    private fun flag(key: String, value: Boolean) = """<boolean name="$key" value="$value" />"""

    private fun snapshot() = mapOf(
        "shared_prefs/oneios.xml" to xml(text("runtime", runtime) + text("image", image) + text("kernel_check", "stale")),
        "shared_prefs/$IKERNEL.xml" to xml(text("choice", "xnu") + flag("pending_ikernel", true) + flag("pending_latest", true)),
        "shared_prefs/$GUNYAH.xml" to xml(text("choice", "conf") + flag("alpha_accepted", true)),
        "shared_prefs/oneos.xml" to xml(text("ui_style", "new") + flag("hide_gms", true) + flag("heat_cap", false) +
            flag("android_roms", true) + flag("allow_screen_lock", true) + flag("share_files", true) +
            text("image_uri", "content://picker/legacy") + text("access_token", "omit") +
            """<set name="acks"><string>old</string></set><int name="before_you_start_ack_version" value="3" />"""),
        "shared_prefs/oneios_platforms.xml" to xml(flag("android_roms", true)),
        "shared_prefs/oneos_usage.xml" to xml(flag("enabled", false) + text("install", "omit")),
        "shared_prefs/oneios_reporting.xml" to xml(flag("shareTelemetry", true) + flag("shareUpgradeFailures", false) +
            text("submittedReports", "omit") + text("telemetrySentFingerprints", "omit") + flag("telemetryHistoryPending", true)),
        "shared_prefs/oneos-update.xml" to xml(text("test_code", "omit")),
        "shared_prefs/oneios-tool.xml" to xml(text("running", "omit")),
        "shared_prefs/download_source.xml" to xml(text("source", "sf")),
        "files/$staged" to manifest.toByteArray(),
        "files/$age" to "123456".toByteArray(),
        "files/oneios-devices.json" to "cached".toByteArray(),
        "files/oneos-files/unknown" to "unverified".toByteArray(),
        "cache/oneios/runtime.tar.zst" to "temporary".toByteArray(),
        "files/logs/session.log" to "omit".toByteArray(),
    )

    @Test fun onlyKnownTypedChoicesAndStagedMetadataSurvive() {
        val data = OneosLegacyData(snapshot())
        assertEquals(
            mapOf(
                "oneios" to mapOf("runtime" to runtime, "image" to image),
                IKERNEL to mapOf("choice" to "xnu"),
                GUNYAH to mapOf("choice" to "conf"),
                "oneos" to mapOf("ui_style" to "new", "hide_gms" to true),
                "oneos_usage" to mapOf("enabled" to false),
                "oneios_reporting" to mapOf("shareUpgradeFailures" to false),
                "download_source" to mapOf("source" to "sf"),
            ), data.settings,
        )
        assertEquals(setOf(staged, age), data.runtimeFiles.keys)
        assertFalse(data.runtimeFiles.getValue(staged).decodeToString().contains("omit"))
        assertEquals("123456", data.runtimeFiles.getValue(age).decodeToString())
    }

    @Test fun neverTreatsUnknownVersionsTypesOrPathsAsSettings() {
        val invalid = text("runtime", runtime.replace("kernel/xnu", "kernel/../xnu")) + text("image", runtime)
        assertTrue(OneosLegacyData.parse("oneios", xml(invalid)).isEmpty())
        assertTrue(OneosLegacyData.parse("oneos", xml(text("hide_gms", "true") + flag("ui_style", true))).isEmpty())
        assertTrue(OneosLegacyData.parse(IKERNEL, xml(text("choice", "other"))).isEmpty())
        assertTrue(OneosLegacyData.parse("oneos_usage", xml(flag("enabled", true))).isEmpty())
        assertTrue(OneosLegacyData(snapshot() - "shared_prefs/oneios.xml").runtimeFiles.isEmpty())
        assertThrows(Exception::class.java) { OneosLegacyData.parse("oneos", "<map>".toByteArray()) }
        assertThrows(Exception::class.java) { OneosLegacyData.parse("oneos", "<!DOCTYPE map><map/>".toByteArray()) }
    }

    @Test fun newChoicesWinEvenAcrossEnginePickersAndOnRetry() {
        val data = OneosLegacyData(snapshot())
        val local = mapOf(
            "oneos" to mapOf("ui_style" to "classic"), "oneios" to mapOf("runtime" to "newer"),
            GUNYAH to mapOf("choice" to "gunyah"), "oneos_usage" to mapOf("enabled" to true),
        )
        val missing = OneosMigration.additions(data, local)
        assertFalse(IKERNEL in missing || GUNYAH in missing || "oneos_usage" in missing)
        assertEquals(mapOf("hide_gms" to true), missing["oneos"])
        assertEquals(mapOf("image" to image), missing["oneios"])
        assertTrue(OneosMigration.additions(data, data.settings).isEmpty())
    }

    @Test fun interruptedEngineImportFillsOnlyTheMissingPart() {
        val data = OneosLegacyData(snapshot())
        val first = mapOf("choice" to "xnu", OneosMigration.IMPORTED_CHOICE to "xnu")
        fun resume(saved: Map<String, Any>) = OneosMigration.additions(data, mapOf(IKERNEL to saved))
        assertEquals(mapOf("choice" to "conf"), resume(first)[GUNYAH])
        assertFalse(IKERNEL in resume(first))
        assertFalse(GUNYAH in resume(first + ("choice" to "ikernel")))
        assertFalse(GUNYAH in resume(first + ("pending_latest" to true)))
        assertFalse(GUNYAH in resume(mapOf("choice" to "xnu")))
    }

    @Test fun missingChangedOrUnreadableSourceDoesNotComplete() {
        val done = temporary.root.toPath().resolve("verified")
        assertEquals(Outcome.FAILED, OneosMigration.migrate(done, old, Choice.MOVE, { null },
            { error("unexpected root") }, { error("unexpected write") }))
        assertEquals(Outcome.EMPTY, OneosMigration.migrate(done, old, Choice.MOVE, { old },
            { emptyMap() }, { error("unexpected write") }))
        var installed = old
        assertEquals(Outcome.FAILED, OneosMigration.migrate(done, old, Choice.MOVE, { installed },
            { installed = old.copy(uid = old.uid + 1); snapshot() }, { error("unexpected write") }))
        assertEquals(Outcome.FAILED, OneosMigration.migrate(done, old, Choice.MOVE, { installed },
            { error("changed before root") }, { error("unexpected write") }))
        assertThrows(Exception::class.java) {
            OneosMigration.migrate(done, old, Choice.MOVE, { old }, { error("denied") }, { error("unexpected write") })
        }
        assertFalse(Files.exists(done))
    }

    @Test fun onlyVerifiedWriteMarksSuccessAndNoLaterReadRuns() {
        val done = temporary.root.toPath().resolve("verified")
        assertThrows(Exception::class.java) {
            OneosMigration.migrate(done, old, Choice.MOVE, { old }, { snapshot() }, { error("verification failed") })
        }
        assertFalse(Files.exists(done))
        assertEquals(Outcome.COPIED, OneosMigration.migrate(done, old, Choice.COPY, { old }, { snapshot() }) {
            assertEquals(runtime, it.settings["oneios"]?.get("runtime"))
            true
        })
        assertTrue(Files.isRegularFile(done))
        assertEquals(Outcome.ALREADY_DONE, OneosMigration.migrate(done, old, Choice.MOVE,
            { error("already migrated") }, { error("unexpected root") }, { error("unexpected write") }))
    }

    @Test fun skipDoesNotReadOneosOrPermitLaterImportAndProtectsUsage() {
        val done = temporary.root.toPath().resolve("verified")
        assertEquals(Outcome.SKIPPED, OneosMigration.migrate(done, old, Choice.SKIP,
            { error("unexpected source check") }, { error("unexpected root") }) {
            assertEquals(mapOf("oneos_usage" to mapOf("enabled" to false)), it.settings)
            assertTrue(it.runtimeFiles.isEmpty())
            assertTrue(OneosMigration.additions(it, mapOf("oneos_usage" to mapOf("enabled" to true))).isEmpty())
            true
        })
        assertFalse(Files.exists(done))
        assertEquals(Outcome.ALREADY_DONE, OneosMigration.migrate(done, old, Choice.COPY,
            { error("already skipped") }, { error("unexpected root") }, { error("unexpected write") }))
    }

    @Test fun onlyExplicitMoveOfCompleteDataCanReachReview() {
        val done = temporary.root.toPath().resolve("verified")
        var installed = old
        assertEquals(Outcome.FAILED, OneosMigration.migrate(done, old, Choice.MOVE, { installed }, { snapshot() }) {
            installed = old.copy(updated = old.updated + 1)
            true
        })
        assertFalse(Files.exists(done))
        assertEquals(Outcome.REVIEW_MOVE, OneosMigration.migrate(done, old, Choice.MOVE, { old }, { snapshot() }) {
            assertTrue(it.runtimeFiles.isNotEmpty())
            assertFalse(Files.exists(done))
            true
        })
        assertTrue(Files.isRegularFile(done))
        assertEquals(Outcome.ALREADY_DONE, OneosMigration.migrate(done, old, Choice.MOVE,
            { error("already migrated") }, { error("unexpected root") }, { error("unexpected write") }))
    }

    @Test fun moveNeverOffersRemovalForEmptyPartialOrConflictingImports() {
        val done = temporary.root.toPath().resolve("verified")
        val unsupported = mapOf("shared_prefs/oneos.xml" to xml(text("token", "secret")))
        assertEquals(Outcome.EMPTY, OneosMigration.migrate(done, old, Choice.MOVE, { old }, { unsupported }) {
            error("no supported data")
        })
        assertThrows(Exception::class.java) {
            OneosMigration.migrate(done, old, Choice.MOVE, { old }, { snapshot() - "files/$age" }) { true }
        }
        assertFalse(Files.exists(done))
        assertEquals(Outcome.KEPT_NEWER, OneosMigration.migrate(done, old, Choice.MOVE, { old }, { snapshot() }) { false })
        assertTrue(Files.isRegularFile(done))
    }

    @Test fun offlineTableSurvivesInterruptedPairAndNeverReplacesANewerFile() {
        val dir = temporary.newFolder()
        val files = OneosLegacyData(snapshot()).runtimeFiles
        dir.resolve(staged).writeBytes(files.getValue(staged))
        assertTrue(OneosMigration.installFiles(dir.toPath(), files))
        assertEquals(123456L, OneiosHostDevices.loadStaged(dir)?.second)
        dir.resolve(staged).writeText("new")
        assertFalse(OneosMigration.installFiles(dir.toPath(), files))
        assertEquals("new", dir.resolve(staged).readText())
        val other = temporary.newFolder().toPath()
        Files.createSymbolicLink(other.resolve(staged), dir.resolve(staged).toPath())
        assertThrows(Exception::class.java) { OneosMigration.installFiles(other, files) }
        assertFalse(Files.exists(other.resolve(age)))
    }

    @Test fun restrictsToAndroidsCurrentCredentialProtectedDirectory() {
        assertTrue(OneosLegacyReader.trustedDirectory("/data/user/11/$TARGET", old.directory))
        assertFalse(OneosLegacyReader.trustedDirectory("/data/user/0/$TARGET", old.directory))
        assertFalse(OneosLegacyReader.trustedDirectory("/data/user/11/$TARGET", old.directory + ".probe"))
        assertFalse(OneosLegacyReader.trustedDirectory("/data/user/11/$TARGET", old.directory + "/../$LEGACY"))
        assertFalse(OneosLegacyReader.trustedDirectory("/data/user_de/11/$TARGET", "/data/user_de/11/$LEGACY"))
        assertThrows(Exception::class.java) { OneosLegacyReader.command(old.directory + "';", old.uid) }
    }

    @Test fun requiresSameAndroidUserAndAllCurrentSigners() {
        val mine = setOf("first", "second")
        assertTrue(OneosMigration.sameOwner(11, 11, mine, mine.reversed().toSet()))
        assertFalse(OneosMigration.sameOwner(11, 0, mine, mine))
        assertFalse(OneosMigration.sameOwner(11, 11, mine, setOf("first")))
        assertFalse(OneosMigration.sameOwner(11, 11, mine, setOf("other")))
        assertFalse(OneosMigration.sameOwner(11, 11, emptySet<String>(), emptySet()))
    }

    // Exercise the actual shell protocol unprivileged, with the identity and directory bound to this temporary tree.
    private fun reader(dir: java.io.File, wrongOwner: Boolean = false): RootShell {
        val uid = Files.getAttribute(dir.toPath(), "unix:uid") as Int
        val base = dir.canonicalPath.replace("'", "'\\''")
        val script = OneosLegacyReader.command(old.directory, old.uid)
            .replace("PATH=/system/bin", "PATH=/usr/bin:/bin")
            .replace(" = 0 ]", " = $uid ]")
            .replace("owner=" + old.uid, "owner=" + if (wrongOwner) uid + 1 else uid)
            .replace(old.directory, base)
        return RootShell(script, launch = listOf("sh", "-c"))
    }

    @Test fun readsFixedFilesWithoutChangingSourceOrFollowingUnlistedNames() {
        assumeTrue(java.io.File("/proc/self/fd").isDirectory)
        val dir = temporary.newFolder()
        val input = snapshot()
        for ((name, bytes) in input) {
            dir.resolve(name).apply { parentFile!!.mkdirs(); writeBytes(bytes) }
        }
        val result = OneosLegacyReader.read(reader(dir))
        assertEquals(input.keys.filter { it in setOf("files/$staged", "files/$age") ||
            it in OneosLegacyData.preferences.map { pref -> "shared_prefs/$pref.xml" } }.toSet(), result.keys)
        for ((name, bytes) in input) {
            assertTrue(dir.resolve(name).readBytes().contentEquals(bytes))
            if (name in result) assertTrue(result.getValue(name).contentEquals(bytes))
        }
        assertThrows(Exception::class.java) { OneosLegacyReader.read(reader(dir, wrongOwner = true)) }
    }

    @Test fun refusesDirectoriesLinksBackupsOversizeAndTruncation() {
        assumeTrue(java.io.File("/proc/self/fd").isDirectory)
        val outside = temporary.newFile().apply { writeText("<map/>") }.toPath()
        fun refused(setup: (java.nio.file.Path) -> Unit) {
            val dir = temporary.newFolder()
            val prefs = dir.toPath().resolve("shared_prefs")
            setup(prefs)
            assertThrows(Exception::class.java) { OneosLegacyReader.read(reader(dir)) }
        }
        refused { Files.createSymbolicLink(it, outside.parent) }
        refused { Files.createSymbolicLink(Files.createDirectory(it).resolve("oneos.xml"), outside) }
        refused { Files.createLink(Files.createDirectory(it).resolve("oneos.xml"), outside) }
        refused { Files.createDirectory(Files.createDirectory(it).resolve("oneos.xml")) }
        refused { Files.createFile(Files.createDirectory(it).resolve("oneos.xml.bak")) }
        refused { Files.write(Files.createDirectory(it).resolve("oneos.xml"), ByteArray(512 * 1024 + 1)) }
        assertThrows(Exception::class.java) { OneosLegacyReader.read(RootShell("echo complete", listOf("sh", "-c"))) }
        assertThrows(Exception::class.java) { OneosLegacyReader.read(RootShell("exit 1", listOf("sh", "-c"))) }
    }
}
