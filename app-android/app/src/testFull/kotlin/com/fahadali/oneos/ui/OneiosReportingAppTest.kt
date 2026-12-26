package com.fahadali.oneos.ui

import com.fahadali.oneos.core.model.OneiosConf
import com.fahadali.oneos.core.model.OneiosCrashDetect
import com.fahadali.oneos.core.model.OneiosFailure
import com.fahadali.oneos.core.model.OneiosIkernelFeatures
import com.fahadali.oneos.core.model.OneiosIssueThread
import com.fahadali.oneos.core.model.OneiosLogFile
import com.fahadali.oneos.core.model.OneiosLogs
import com.fahadali.oneos.core.model.OneiosReportDraft
import com.fahadali.oneos.core.model.OneiosUpgrade
import com.fahadali.oneos.core.model.OneiosUpgradeQueue
import com.fahadali.oneos.core.root.OneiosFlow
import com.fahadali.oneos.core.root.OneiosStatus
import com.fahadali.oneos.session.AppUpdateBusyCheck
import com.fahadali.oneos.session.OldStagesJob
import com.fahadali.oneos.session.OneiosGpu
import com.fahadali.oneos.session.OneiosJob
import com.fahadali.oneos.session.OneiosToolJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests in `:app` (`:app:testFullDebugUnitTest`) covering app-layer failure routing,
 * operation classification, deduplication, prefilled error-report drafts, and crash/issue workflows.
 */
class OneiosReportingAppTest {
    @Test
    fun currentPreflightAndSwitchBlockReportsUntilRecheckedWithoutBlockingReturn() {
        val refusal = "hardware Metal preflight failed: Could not open module param file | " +
            "metal2vulkan-runtime refused it (Mali-G57 MC2: the device is below the runtime's fl"
        val checked = OneiosStatus.parse(listOf("stage present", "session none never", "ready 0 $refusal"))
        val failure = OneiosFailure("Checking this phone", "iKernel check failed", "", refusal)
        val driver = failure.copy(detail = "hardware Metal preflight failed: failed to load driver")
        val ready = checked.copy(ready = true, notReady = null)
        try {
            OneiosGpu.checked(ready)
            assertFalse(OneiosErrors.reportable(failure))
            assertTrue(OneiosErrors.reportable(driver))
            OneiosGpu.checked(checked)
            assertEquals(549, OneiosGpu.unsupportedCached()?.trackingIssue)
            assertFalse(OneiosErrors.reportable(driver))
            val input = OneiosFlow.Input(checked, offered = true)
            val flow = OneiosFlow.of(input)
            assertEquals("GPU not supported", flow.problem?.title)
            assertEquals(OneiosFlow.Next.SESSION_LOGS, flow.next)
            assertEquals(OneiosFlow.Next.BACK_TO_ONE_UI, OneiosFlow.of(input.copy(status = checked.copy(sessionOpen = true))).next)
            OneiosGpu.checked(ready)
            assertTrue(OneiosErrors.reportable(driver))
            OneiosGpu.switchFailed("PREFLIGHT REFUSED: ONEIOS_GPU_UNSUPPORTED: missing shaderOutputLayer")
            assertNotNull(OneiosGpu.unsupportedCached())
            OneiosGpu.checked(ready.copy(checking = true))
            assertNotNull(OneiosGpu.unsupportedCached())
            OneiosGpu.checked(checked.copy(notReady = driver.detail))
            assertTrue(OneiosErrors.reportable(driver))
        } finally {
            OneiosGpu.checked(ready)
        }
    }

    @Test
    fun crashChecksIncludeEvidenceClippedOutOfTheDraft() {
        val crash = OneiosCrashDetect.DetectedCrash("key", OneiosCrashDetect.CrashKind.SETUP, "setup failed",
            "failure", List(15) { "x".repeat(170) } + "ONEIOS_GPU_UNSUPPORTED", null)
        assertFalse("ONEIOS_GPU_UNSUPPORTED" in crash.reportBrokenText())
        assertNotNull(crash.gpuRefusal())
        assertNull(crash.copy(redactedTail = listOf("Mali-G68 driver failed")).gpuRefusal())
    }

    @Test
    fun automaticFailureReportingCoversSetupGunyahIkernelSwitchAndUpgradesWithoutBlockingSwitchOnAppUpdate() {
        assertEquals(OneiosUpgrade.Kind.GUNYAH, OneiosUpgradeReports.kind(OneiosFlow.Job.GUNYAH_PREPARE))
        assertEquals(OneiosUpgrade.Kind.GUNYAH, OneiosUpgradeReports.kind(OneiosFlow.Job.GUNYAH_RESET))
        assertEquals(OneiosUpgrade.Kind.IKERNEL, OneiosUpgradeReports.kind(OneiosFlow.Job.REPAIR_IKERNEL))
        assertEquals(OneiosUpgrade.Kind.SWITCH, OneiosUpgradeReports.kind(OneiosFlow.Job.SWITCH))
        assertEquals(OneiosUpgrade.Kind.NATIVE, OneiosUpgradeReports.kind(OneiosFlow.Job.UPDATE_IKERNEL))
        assertEquals(OneiosUpgrade.Kind.RUNTIME, OneiosUpgradeReports.kind(OneiosFlow.Job.DOWNLOAD_RUNTIME))
        assertEquals(OneiosUpgrade.Kind.IMAGE, OneiosUpgradeReports.kind(OneiosFlow.Job.IMPORT_IMAGE))
        assertEquals(OneiosUpgrade.Kind.KERNEL, OneiosUpgradeReports.kind(OneiosFlow.Job.FINISH_KERNEL))
        assertEquals(OneiosUpgrade.Kind.ADDON, OneiosUpgradeReports.kind(OneiosFlow.Job.ADDON_MERGE))
        assertNull(OneiosUpgradeReports.kind(OneiosFlow.Job.CHECK))
        assertNull(OneiosUpgradeReports.kind(OneiosFlow.Job.RETURN))

        assertTrue(OneiosUpgradeReports.blocksDuringAppUpdate(OneiosFlow.Job.UPDATE_IKERNEL))
        assertTrue(OneiosUpgradeReports.blocksDuringAppUpdate(OneiosFlow.Job.GUNYAH_PREPARE))
        assertFalse(OneiosUpgradeReports.blocksDuringAppUpdate(OneiosFlow.Job.SWITCH))
        assertFalse(OneiosUpgradeReports.blocksDuringAppUpdate(OneiosFlow.Job.RETURN))

        assertEquals("Gunyah setup", OneiosUpgradeReports.operationLabel(OneiosFlow.Job.GUNYAH_PREPARE))
        assertEquals("Switch to iOS", OneiosUpgradeReports.operationLabel(OneiosFlow.Job.SWITCH))
    }

    @Test
    fun failureReportFormattingDeduplicationAndPrefillEndToEnd() {
        val now = 1_765_000_000_000L
        val opA = OneiosUpgrade(OneiosUpgrade.Kind.SWITCH, "0.5.190", "0.1.101", "24B156", null, now)
        opA.progress(OneiosUpgrade.Stage.PREFLIGHT, now + 200)
        val conf = OneiosConf.Show.plain(
            """
            engine=ikernel
            ikernel-features=-port-limit,-frame-hint
            identity-serial=PRIVATE_SERIAL
            identity-imei=352099001761481
            """.trimIndent(),
        )
        val settings = OneiosReportDraft.sanitizedConfSettings(conf)
        assertTrue("engine=ikernel" in settings)
        assertTrue("ikernel-features=-port-limit,-frame-hint" in settings)
        assertFalse(settings.any { it.contains("identity") || it.contains("PRIVATE_SERIAL") || it.contains("352099001761481") })

        val ctx = OneiosUpgrade.Context(
            operation = OneiosUpgradeReports.operationLabel(OneiosFlow.Job.SWITCH),
            engine = "ikernel",
            deviceModel = "SM-S928B",
            phaseLabel = "Running pre-switch checks",
            errorSummary = "preflight refused: display busy",
            settings = settings,
            logTail = listOf("CHECKING: display", "PREFLIGHT REFUSED: display busy"),
        )
        val f1 = opA.failure("preflight refused: display busy", now + 400, "24B156", ctx)
        val f2 = opA.failure("preflight refused: display busy", now + 900, "24B156", ctx.copy(logTail = listOf("retry 2")))
        assertEquals(f1.key, f2.key)
        val queue = OneiosUpgradeQueue.enqueue(
            OneiosUpgradeQueue.enqueue(emptyList(), f1, now, consent = true),
            f2,
            now + 1000,
            consent = true,
        )
        assertEquals(1, queue.size)

        val prefill = OneiosReportDraft.prefillFromFailure(
            OneiosFailure("Gunyah setup", "crosvm failed", "Retry setup", "exit code 1"),
        )
        assertTrue(prefill.broken.contains("Operation failed: Gunyah setup"))
        assertTrue(prefill.broken.contains("Error: crosvm failed"))
        assertTrue(prefill.broken.contains("Details: exit code 1"))
    }

    @Test
    fun crashDetectionAndIssueThreadProgressAndIkernelFeaturesWorkTogether() {
        val panicLog = OneiosLogFile(
            id = OneiosLogs.SESSION,
            bytes = 2048,
            modified = 1_765_000_000L,
            tail = listOf("[  3.000] xnuhost I exit 4"),
        )
        val crash = OneiosCrashDetect.detect(
            lastReturn = "inplace",
            lastReturnDetail = null,
            listing = OneiosLogs.Listing(false, listOf(panicLog)),
            nowEpochSec = 1_765_000_100L,
        )
        assertNotNull(crash)
        assertTrue(crash!!.reportBrokenText().contains("iOS session crashed"))

        val parsed = OneiosIkernelFeatures.parse("-port-limit,-frame-hint,-custom-next")
        assertEquals("-port-limit,-frame-hint,-custom-next", OneiosIkernelFeatures.format(parsed))
        assertEquals(
            OneiosIssueThread.ProgressStatus.IN_PROGRESS,
            OneiosIssueThread.progressStatus(OneiosIssueThread.IssueState.OPEN, listOf("in-progress"), false),
        )
    }

    /** Regression for #436: AppUpdater must not fail with "OneOS is busy" while read-only checks run on resume. */
    @Test
    fun appUpdaterIgnoresReadOnlyChecksAndBlocksOnlyMutatingJobs() {
        // Read-only checks active at the same time (typical onResume state when user taps Download & Install).
        assertFalse(
            AppUpdateBusyCheck.isBlocked(
                oneiosPhase = OneiosJob.Phase.CHECKING,
                toolFlow = OneiosToolJob.Flow.SUMS,
                stageCheckBusy = true,
                logJobBusy = true,
                oldStagesPhase = OldStagesJob.Phase.LISTING,
            ),
        )
        for (readFlow in listOf(
            OneiosToolJob.Flow.SUMS,
            OneiosToolJob.Flow.CPU,
            OneiosToolJob.Flow.LOG,
            OneiosToolJob.Flow.IOSLOG_BOOTS,
            OneiosToolJob.Flow.IOSLOG_SHOW,
        )) {
            assertFalse(
                "read flow $readFlow should not block app update",
                AppUpdateBusyCheck.isBlocked(toolFlow = readFlow),
            )
        }

        // Mutating jobs must block app self-update.
        for (mutPhase in listOf(
            OneiosJob.Phase.DOWNLOADING,
            OneiosJob.Phase.STAGING,
            OneiosJob.Phase.SWITCHING,
            OneiosJob.Phase.REMOVING,
        )) {
            assertTrue(
                "mutating phase $mutPhase must block app update",
                AppUpdateBusyCheck.isBlocked(oneiosPhase = mutPhase),
            )
        }
        for (workFlow in listOf(OneiosToolJob.Flow.MAKE_IMAGE, OneiosToolJob.Flow.KERNEL)) {
            assertTrue(
                "work flow $workFlow must block app update",
                AppUpdateBusyCheck.isBlocked(toolFlow = workFlow),
            )
        }
        assertTrue(AppUpdateBusyCheck.isBlocked(prepareBusy = true))
        assertTrue(AppUpdateBusyCheck.isBlocked(launchBusy = true))
        assertTrue(AppUpdateBusyCheck.isBlocked(oldStagesPhase = OldStagesJob.Phase.DELETING))
        assertTrue(AppUpdateBusyCheck.isBlocked(oldStagesPhase = OldStagesJob.Phase.RESTORING))
        assertTrue(AppUpdateBusyCheck.isBlocked(removeBusy = true))
        assertTrue(AppUpdateBusyCheck.isBlocked(confWriting = true))
        assertTrue(AppUpdateBusyCheck.isBlocked(storageSaving = true))
    }
}
